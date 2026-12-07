// Package obscura manages the obscura-mcp headless browser subprocess
// with obscura-ssrf SSRF protection flags, a strict concurrent-tab cap for
// low-RAM mobile environments, and subprocess health monitoring.
package obscura

import (
	"context"
	"errors"
	"fmt"
	"os/exec"
	"strconv"
	"sync"
	"time"

	"gemini-server/pkg/procgroup"
)

const (
	// DefaultBinary is the expected obscura-mcp executable on PATH.
	DefaultBinary = "obscura-mcp"
	// DefaultMaxConcurrentTabs caps open browser tabs to protect Android/Termux RAM.
	DefaultMaxConcurrentTabs = 2
	// DefaultHealthTimeout bounds subprocess health checks.
	DefaultHealthTimeout = 2 * time.Second
)

var (
	// ErrBinaryNotFound is returned when obscura-mcp is not installed on PATH or at Config.BinaryPath.
	ErrBinaryNotFound = errors.New("obscura: obscura-mcp binary not found")
	// ErrAlreadyRunning is returned when Start is called while the subprocess is active.
	ErrAlreadyRunning = errors.New("obscura: subprocess already running")
)

// SSRFPolicy configures the obscura-ssrf network guard passed to obscura-mcp.
type SSRFPolicy struct {
	Enabled          bool     `json:"enabled"`
	BlockPrivateIPs  bool     `json:"block_private_ips"`
	BlockMetadataIPs bool     `json:"block_metadata_ips"`
	AllowHosts       []string `json:"allow_hosts,omitempty"`
}

// Config configures the obscura-mcp headless browser adapter.
type Config struct {
	BinaryPath        string     `json:"binary_path"`
	MaxConcurrentTabs int        `json:"max_concurrent_tabs"`
	Headless          bool       `json:"headless"`
	SSRF              SSRFPolicy `json:"ssrf"`
	ExtraArgs         []string   `json:"extra_args,omitempty"`
}

// DefaultConfig returns a mobile-safe configuration with obscura-ssrf enabled
// and a 2-tab cap to keep Chromium/WebView memory bounded.
func DefaultConfig() Config {
	return Config{
		BinaryPath:        DefaultBinary,
		MaxConcurrentTabs: DefaultMaxConcurrentTabs,
		Headless:          true,
		SSRF: SSRFPolicy{
			Enabled:          true,
			BlockPrivateIPs:  true,
			BlockMetadataIPs: true,
		},
	}
}

// Status summarizes the runtime health and safety posture of obscura-mcp.
type Status struct {
	Available         bool       `json:"available"`
	Running           bool       `json:"running"`
	Healthy           bool       `json:"healthy"`
	BinaryPath        string     `json:"binary_path"`
	PID               int        `json:"pid,omitempty"`
	MaxConcurrentTabs int        `json:"max_concurrent_tabs"`
	SSRF              SSRFPolicy `json:"ssrf"`
	StartedAt         *time.Time `json:"started_at,omitempty"`
	LastError         string     `json:"last_error,omitempty"`
}

// Manager supervises a single obscura-mcp subprocess lifecycle.
type Manager struct {
	mu        sync.RWMutex
	cfg       Config
	cmd       *exec.Cmd
	waitDone  chan struct{}
	running   bool
	startedAt time.Time
	lastErr   string
}

// NewManager creates an obscura-mcp subprocess manager with normalized defaults.
func NewManager(cfg Config) *Manager {
	if cfg.BinaryPath == "" {
		cfg.BinaryPath = DefaultBinary
	}
	if cfg.MaxConcurrentTabs <= 0 {
		cfg.MaxConcurrentTabs = DefaultMaxConcurrentTabs
	}
	return &Manager{cfg: cfg}
}

// ResolveBinary returns the resolved executable path if present on disk or PATH.
func (m *Manager) ResolveBinary() (string, error) {
	m.mu.RLock()
	bin := m.cfg.BinaryPath
	m.mu.RUnlock()

	resolved, err := exec.LookPath(bin)
	if err != nil {
		return "", fmt.Errorf("%w (%s): %v", ErrBinaryNotFound, bin, err)
	}
	return resolved, nil
}

// Available reports whether the configured obscura-mcp binary can be located.
func (m *Manager) Available() bool {
	_, err := m.ResolveBinary()
	return err == nil
}

// BuildArgs constructs the CLI flags for obscura-mcp including obscura-ssrf
// safety flags and the concurrent tab limit.
func (m *Manager) BuildArgs() []string {
	m.mu.RLock()
	defer m.mu.RUnlock()
	return m.buildArgsLocked()
}

// Start launches obscura-mcp in its own process group.
func (m *Manager) Start(ctx context.Context) error {
	resolved, err := m.ResolveBinary()
	if err != nil {
		m.mu.Lock()
		m.lastErr = err.Error()
		m.mu.Unlock()
		return err
	}

	m.mu.Lock()
	if m.running {
		m.mu.Unlock()
		return ErrAlreadyRunning
	}
	args := m.buildArgsLocked()
	cmd := exec.CommandContext(ctx, resolved, args...)
	procgroup.Setup(cmd)
	procgroup.HideConsole(cmd)

	if err := cmd.Start(); err != nil {
		m.lastErr = err.Error()
		m.mu.Unlock()
		return fmt.Errorf("obscura: start failed: %w", err)
	}

	done := make(chan struct{})
	m.cmd = cmd
	m.waitDone = done
	m.running = true
	m.startedAt = time.Now().UTC()
	m.lastErr = ""
	m.mu.Unlock()

	go m.reap(cmd, done)
	return nil
}

func (m *Manager) buildArgsLocked() []string {
	cfg := m.cfg
	args := make([]string, 0, 8+len(cfg.SSRF.AllowHosts)+len(cfg.ExtraArgs))
	if cfg.Headless {
		args = append(args, "--headless")
	}
	args = append(args, "--max-tabs", strconv.Itoa(cfg.MaxConcurrentTabs))
	if cfg.SSRF.Enabled {
		args = append(args, "--obscura-ssrf")
		if cfg.SSRF.BlockPrivateIPs {
			args = append(args, "--ssrf-block-private")
		}
		if cfg.SSRF.BlockMetadataIPs {
			args = append(args, "--ssrf-block-metadata")
		}
		for _, host := range cfg.SSRF.AllowHosts {
			if host != "" {
				args = append(args, "--ssrf-allow-host", host)
			}
		}
	}
	args = append(args, cfg.ExtraArgs...)
	return args
}

func (m *Manager) reap(cmd *exec.Cmd, done chan struct{}) {
	err := cmd.Wait()
	m.mu.Lock()
	if m.cmd == cmd {
		m.running = false
		m.cmd = nil
		if err != nil {
			m.lastErr = err.Error()
		}
	}
	m.mu.Unlock()
	close(done)
}

// Stop terminates the obscura-mcp process group gracefully, falling back to SIGKILL.
func (m *Manager) Stop() error {
	m.mu.Lock()
	cmd := m.cmd
	done := m.waitDone
	running := m.running
	m.mu.Unlock()

	if !running || cmd == nil || cmd.Process == nil {
		return nil
	}

	pid := cmd.Process.Pid
	procgroup.Terminate(pid, false)

	select {
	case <-done:
		return nil
	case <-time.After(2 * time.Second):
		procgroup.Terminate(pid, true)
		select {
		case <-done:
		case <-time.After(1 * time.Second):
		}
		return nil
	}
}

// Health performs a liveness check on the obscura-mcp subprocess and returns Status.
func (m *Manager) Health(ctx context.Context) Status {
	if ctx == nil {
		var cancel context.CancelFunc
		ctx, cancel = context.WithTimeout(context.Background(), DefaultHealthTimeout)
		defer cancel()
	}

	resolved, binErr := m.ResolveBinary()

	m.mu.RLock()
	cfg := m.cfg
	running := m.running
	cmd := m.cmd
	startedAt := m.startedAt
	lastErr := m.lastErr
	m.mu.RUnlock()

	status := Status{
		Available:         binErr == nil,
		Running:           running,
		BinaryPath:        cfg.BinaryPath,
		MaxConcurrentTabs: cfg.MaxConcurrentTabs,
		SSRF:              cfg.SSRF,
		LastError:         lastErr,
	}
	if resolved != "" {
		status.BinaryPath = resolved
	} else if binErr != nil && status.LastError == "" {
		status.LastError = binErr.Error()
	}

	if running && cmd != nil && cmd.Process != nil {
		status.PID = cmd.Process.Pid
		t := startedAt
		status.StartedAt = &t
		if ctx.Err() == nil {
			status.Healthy = true
		}
	}

	return status
}
