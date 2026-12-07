// Package autoupdate provides sandboxed GitHub CLI release checking,
// isolated canary validation, and atomic rollback management for Chitti.
package autoupdate

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"
)

var (
	// ErrNoUpdate indicates the current version is already up to date.
	ErrNoUpdate = errors.New("autoupdate: no newer release available")
	// ErrQuarantined indicates the candidate release was previously quarantined after a failed boot or canary.
	ErrQuarantined = errors.New("autoupdate: release is quarantined")
	// ErrNoRollbackSlot indicates no previous good slot exists to roll back to.
	ErrNoRollbackSlot = errors.New("autoupdate: no previous slot available for rollback")
	// ErrChecksumMismatch indicates a downloaded asset failed SHA-256 verification.
	ErrChecksumMismatch = errors.New("autoupdate: sha256 checksum mismatch")
	// ErrUnknownBinary indicates the requested binary is not in the tracked release list.
	ErrUnknownBinary = errors.New("autoupdate: unknown tracked binary")
)

// TrackedBinary describes a CLI or agent binary tracked for GitHub Release auto-updates.
type TrackedBinary struct {
	Name         string   `json:"name"`
	Owner        string   `json:"owner"`
	Repo         string   `json:"repo"`
	BinaryName   string   `json:"binary_name"`
	AssetPattern string   `json:"asset_pattern,omitempty"`
	CanaryArgs   []string `json:"canary_args,omitempty"`
}

// DefaultTrackedBinaries returns the canonical list of GitHub release binaries tracked by Chitti.
func DefaultTrackedBinaries() []TrackedBinary {
	return []TrackedBinary{
		{
			Name:       "opencode",
			Owner:      "anomalyco",
			Repo:       "opencode",
			BinaryName: "opencode",
			CanaryArgs: []string{"--version"},
		},
		{
			Name:       "claude",
			Owner:      "anthropics",
			Repo:       "claude-code",
			BinaryName: "claude",
			CanaryArgs: []string{"--version"},
		},
		{
			Name:       "codex",
			Owner:      "openai",
			Repo:       "codex",
			BinaryName: "codex",
			CanaryArgs: []string{"--version"},
		},
		{
			Name:       "agy",
			Owner:      "antigem",
			Repo:       "agy",
			BinaryName: "agy",
			CanaryArgs: []string{"--version"},
		},
		{
			Name:       "obscura",
			Owner:      "antigem",
			Repo:       "obscura",
			BinaryName: "obscura",
			CanaryArgs: []string{"--version"},
		},
	}
}

// LookupTrackedBinary finds a tracked binary definition by name (case-insensitive).
func LookupTrackedBinary(name string) (TrackedBinary, bool) {
	target := strings.ToLower(strings.TrimSpace(name))
	for _, b := range DefaultTrackedBinaries() {
		if strings.ToLower(b.Name) == target {
			return b, true
		}
	}
	return TrackedBinary{}, false
}

// ReleaseAsset describes a single downloadable binary asset from a GitHub release.
type ReleaseAsset struct {
	Name        string `json:"name"`
	DownloadURL string `json:"browser_download_url"`
	Size        int64  `json:"size"`
	SHA256      string `json:"sha256,omitempty"`
}

// ReleaseInfo represents a candidate GitHub release selected for the host platform.
type ReleaseInfo struct {
	TagName    string         `json:"tag_name"`
	Prerelease bool           `json:"prerelease"`
	Assets     []ReleaseAsset `json:"assets"`
}

// ReleaseChecker queries GitHub Releases with ETag caching and verifies downloaded assets.
type ReleaseChecker struct {
	Owner             string
	Repo              string
	CurrentVersion    string
	IncludePrerelease bool
	AssetPattern      string
	HTTPClient        *http.Client
	BaseAPIURL        string

	mu   sync.Mutex
	etag string
}

// NewReleaseChecker constructs a ReleaseChecker with sane defaults for GitHub Releases.
func NewReleaseChecker(owner, repo, currentVersion string) *ReleaseChecker {
	return &ReleaseChecker{
		Owner:          owner,
		Repo:           repo,
		CurrentVersion: currentVersion,
		AssetPattern:   fmt.Sprintf("%s-%s", runtime.GOOS, runtime.GOARCH),
		HTTPClient:     &http.Client{Timeout: 30 * time.Second},
		BaseAPIURL:     "https://api.github.com",
	}
}

// CheckLatest fetches the newest matching release, skipping quarantined versions.
func (rc *ReleaseChecker) CheckLatest(ctx context.Context, isQuarantined func(version string) bool) (*ReleaseInfo, *ReleaseAsset, error) {
	if rc.Owner == "" || rc.Repo == "" {
		return nil, nil, errors.New("autoupdate: owner and repo are required")
	}
	base := strings.TrimRight(rc.BaseAPIURL, "/")
	if base == "" {
		base = "https://api.github.com"
	}
	endpoint := fmt.Sprintf("%s/repos/%s/%s/releases/latest", base, rc.Owner, rc.Repo)
	if rc.IncludePrerelease {
		endpoint = fmt.Sprintf("%s/repos/%s/%s/releases?per_page=10", base, rc.Owner, rc.Repo)
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return nil, nil, err
	}
	req.Header.Set("Accept", "application/vnd.github+json")
	req.Header.Set("User-Agent", "chitti-autoupdate/1")

	rc.mu.Lock()
	if rc.etag != "" {
		req.Header.Set("If-None-Match", rc.etag)
	}
	rc.mu.Unlock()

	client := rc.HTTPClient
	if client == nil {
		client = &http.Client{Timeout: 30 * time.Second}
	}
	resp, err := client.Do(req)
	if err != nil {
		return nil, nil, err
	}
	defer resp.Body.Close()

	if resp.StatusCode == http.StatusNotModified {
		return nil, nil, ErrNoUpdate
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, nil, fmt.Errorf("autoupdate: github api returned %s", resp.Status)
	}
	if etag := resp.Header.Get("ETag"); etag != "" {
		rc.mu.Lock()
		rc.etag = etag
		rc.mu.Unlock()
	}

	body, err := io.ReadAll(io.LimitReader(resp.Body, 4*1024*1024))
	if err != nil {
		return nil, nil, err
	}

	var candidates []ReleaseInfo
	if rc.IncludePrerelease {
		if err := json.Unmarshal(body, &candidates); err != nil {
			return nil, nil, err
		}
	} else {
		var single ReleaseInfo
		if err := json.Unmarshal(body, &single); err != nil {
			return nil, nil, err
		}
		candidates = append(candidates, single)
	}

	for i := range candidates {
		rel := &candidates[i]
		ver := strings.TrimPrefix(rel.TagName, "v")
		if ver == "" || ver == strings.TrimPrefix(rc.CurrentVersion, "v") {
			continue
		}
		if isQuarantined != nil && isQuarantined(rel.TagName) {
			return nil, nil, fmt.Errorf("%w: %s", ErrQuarantined, rel.TagName)
		}
		asset := rc.selectAsset(rel.Assets)
		if asset != nil {
			return rel, asset, nil
		}
	}
	return nil, nil, ErrNoUpdate
}

func (rc *ReleaseChecker) selectAsset(assets []ReleaseAsset) *ReleaseAsset {
	pattern := rc.AssetPattern
	if pattern == "" {
		pattern = fmt.Sprintf("%s-%s", runtime.GOOS, runtime.GOARCH)
	}
	for i := range assets {
		if strings.Contains(assets[i].Name, pattern) {
			return &assets[i]
		}
	}
	return nil
}

// DownloadAndVerify downloads an asset into stagingPath and verifies its SHA-256 when expectedSHA256 is non-empty.
func (rc *ReleaseChecker) DownloadAndVerify(ctx context.Context, asset *ReleaseAsset, stagingPath, expectedSHA256 string) error {
	if asset == nil || asset.DownloadURL == "" {
		return errors.New("autoupdate: asset download url is required")
	}
	if err := os.MkdirAll(filepath.Dir(stagingPath), 0o700); err != nil {
		return err
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, asset.DownloadURL, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", "chitti-autoupdate/1")

	client := rc.HTTPClient
	if client == nil {
		client = &http.Client{Timeout: 2 * time.Minute}
	}
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()

	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("autoupdate: asset download returned %s", resp.Status)
	}

	tmpFile, err := os.CreateTemp(filepath.Dir(stagingPath), ".dl-*")
	if err != nil {
		return err
	}
	tmpName := tmpFile.Name()
	cleanup := true
	defer func() {
		if cleanup {
			_ = os.Remove(tmpName)
		}
	}()

	hasher := sha256.New()
	if _, err := io.Copy(io.MultiWriter(tmpFile, hasher), resp.Body); err != nil {
		_ = tmpFile.Close()
		return err
	}
	if err := tmpFile.Chmod(0o700); err != nil {
		_ = tmpFile.Close()
		return err
	}
	if err := tmpFile.Close(); err != nil {
		return err
	}

	if expectedSHA256 != "" {
		got := hex.EncodeToString(hasher.Sum(nil))
		if !strings.EqualFold(got, strings.TrimSpace(expectedSHA256)) {
			return fmt.Errorf("%w: expected %s, got %s", ErrChecksumMismatch, expectedSHA256, got)
		}
	}

	if err := os.Rename(tmpName, stagingPath); err != nil {
		return err
	}
	cleanup = false
	return nil
}

// CanaryProbe defines a single deterministic command-line probe executed against a staged binary.
type CanaryProbe struct {
	Args           []string
	ExpectedSubstr string
}

// SandboxCanary executes candidate binaries in an isolated temporary environment before promotion.
type SandboxCanary struct {
	Timeout time.Duration
	Probes  []CanaryProbe
}

// NewSandboxCanary returns a SandboxCanary configured with default version and capability probes.
func NewSandboxCanary() *SandboxCanary {
	return &SandboxCanary{
		Timeout: 10 * time.Second,
		Probes: []CanaryProbe{
			{Args: []string{"--version"}},
			{Args: []string{"relocate-debs", "--check"}, ExpectedSubstr: "antigem-relocate-debs/1"},
		},
	}
}

// Validate runs all configured probes against candidatePath inside a stripped sandbox directory.
func (sc *SandboxCanary) Validate(ctx context.Context, candidatePath string) error {
	info, err := os.Stat(candidatePath)
	if err != nil {
		return fmt.Errorf("autoupdate: canary stat failed: %w", err)
	}
	if !info.Mode().IsRegular() {
		return errors.New("autoupdate: canary candidate is not a regular file")
	}

	sandboxDir, err := os.MkdirTemp("", "chitti-canary-*")
	if err != nil {
		return err
	}
	defer os.RemoveAll(sandboxDir)

	timeout := sc.Timeout
	if timeout <= 0 {
		timeout = 10 * time.Second
	}

	env := []string{
		"HOME=" + sandboxDir,
		"TMPDIR=" + sandboxDir,
		"PATH=" + filepath.Dir(candidatePath),
		"CHITTI_SANDBOX=1",
	}

	for _, probe := range sc.Probes {
		pCtx, cancel := context.WithTimeout(ctx, timeout)
		cmd := exec.CommandContext(pCtx, candidatePath, probe.Args...)
		cmd.Dir = sandboxDir
		cmd.Env = env

		var out bytes.Buffer
		cmd.Stdout = &out
		cmd.Stderr = &out

		err := cmd.Run()
		cancel()
		if err != nil {
			return fmt.Errorf("autoupdate: canary probe %v failed: %w (output: %s)", probe.Args, err, strings.TrimSpace(out.String()))
		}
		if probe.ExpectedSubstr != "" && !strings.Contains(out.String(), probe.ExpectedSubstr) {
			return fmt.Errorf("autoupdate: canary probe %v missing %q in output", probe.Args, probe.ExpectedSubstr)
		}
	}
	return nil
}

// UpdateState persists active/previous slot metadata, boot attempt counters, and quarantined versions.
type UpdateState struct {
	CurrentVersion  string   `json:"current_version"`
	PreviousVersion string   `json:"previous_version"`
	BootAttempts    int      `json:"boot_attempts"`
	MaxBootAttempts int      `json:"max_boot_attempts"`
	Quarantined     []string `json:"quarantined,omitempty"`
}

// RollbackManager coordinates atomic slot swaps, boot health tracking, and automatic rollback.
type RollbackManager struct {
	mu         sync.Mutex
	rootDir    string
	binaryName string
	state      UpdateState
}

// NewRollbackManager initializes or loads a RollbackManager rooted at rootDir for binaryName.
func NewRollbackManager(rootDir, binaryName string) (*RollbackManager, error) {
	if rootDir == "" || binaryName == "" {
		return nil, errors.New("autoupdate: rootDir and binaryName are required")
	}
	rm := &RollbackManager{
		rootDir:    rootDir,
		binaryName: binaryName,
		state: UpdateState{
			MaxBootAttempts: 3,
		},
	}
	if err := os.MkdirAll(rm.currentDir(), 0o700); err != nil {
		return nil, err
	}
	if err := os.MkdirAll(rm.previousDir(), 0o700); err != nil {
		return nil, err
	}
	if err := rm.loadState(); err != nil {
		return nil, err
	}
	return rm, nil
}

func (rm *RollbackManager) statePath() string   { return filepath.Join(rm.rootDir, "state.json") }
func (rm *RollbackManager) currentDir() string  { return filepath.Join(rm.rootDir, "slots", "current") }
func (rm *RollbackManager) previousDir() string { return filepath.Join(rm.rootDir, "slots", "previous") }

// CurrentBinary returns the path to the active slot binary.
func (rm *RollbackManager) CurrentBinary() string {
	return filepath.Join(rm.currentDir(), rm.binaryName)
}

// PreviousBinary returns the path to the last-known-good slot binary.
func (rm *RollbackManager) PreviousBinary() string {
	return filepath.Join(rm.previousDir(), rm.binaryName)
}

// IsQuarantined reports whether version has been quarantined due to prior failures.
func (rm *RollbackManager) IsQuarantined(version string) bool {
	rm.mu.Lock()
	defer rm.mu.Unlock()
	for _, q := range rm.state.Quarantined {
		if q == version {
			return true
		}
	}
	return false
}

// Commit promotes a canary-verified staged binary into the current slot, preserving the prior binary in previous.
func (rm *RollbackManager) Commit(stagedPath, newVersion string) error {
	rm.mu.Lock()
	defer rm.mu.Unlock()

	cur := rm.CurrentBinary()
	prev := rm.PreviousBinary()

	if _, err := os.Stat(cur); err == nil {
		if err := copyFileAtomic(cur, prev, 0o700); err != nil {
			return fmt.Errorf("autoupdate: backup current slot: %w", err)
		}
		rm.state.PreviousVersion = rm.state.CurrentVersion
	}

	if err := os.Rename(stagedPath, cur); err != nil {
		if copyErr := copyFileAtomic(stagedPath, cur, 0o700); copyErr != nil {
			return fmt.Errorf("autoupdate: promote staged binary: %w", copyErr)
		}
		_ = os.Remove(stagedPath)
	}

	rm.state.CurrentVersion = newVersion
	rm.state.BootAttempts = 0
	return rm.saveStateLocked()
}

// RecordBootAttempt increments the boot counter and triggers automatic rollback if MaxBootAttempts is reached.
// It returns true if a rollback was executed.
func (rm *RollbackManager) RecordBootAttempt() (rolledBack bool, err error) {
	rm.mu.Lock()
	defer rm.mu.Unlock()

	rm.state.BootAttempts++
	maxAttempts := rm.state.MaxBootAttempts
	if maxAttempts <= 0 {
		maxAttempts = 3
	}
	if rm.state.BootAttempts >= maxAttempts {
		if rbErr := rm.rollbackLocked(); rbErr != nil {
			return false, rbErr
		}
		return true, nil
	}
	return false, rm.saveStateLocked()
}

// MarkHealthy resets the boot attempt counter after the active binary passes post-swap health checks.
func (rm *RollbackManager) MarkHealthy() error {
	rm.mu.Lock()
	defer rm.mu.Unlock()

	rm.state.BootAttempts = 0
	return rm.saveStateLocked()
}

// Rollback quarantines the current version and restores the previous slot binary.
func (rm *RollbackManager) Rollback() error {
	rm.mu.Lock()
	defer rm.mu.Unlock()
	return rm.rollbackLocked()
}

func (rm *RollbackManager) rollbackLocked() error {
	prev := rm.PreviousBinary()
	if _, err := os.Stat(prev); err != nil {
		return fmt.Errorf("%w: %v", ErrNoRollbackSlot, err)
	}
	if err := copyFileAtomic(prev, rm.CurrentBinary(), 0o700); err != nil {
		return fmt.Errorf("autoupdate: restore previous slot: %w", err)
	}
	if rm.state.CurrentVersion != "" {
		already := false
		for _, q := range rm.state.Quarantined {
			if q == rm.state.CurrentVersion {
				already = true
				break
			}
		}
		if !already {
			rm.state.Quarantined = append(rm.state.Quarantined, rm.state.CurrentVersion)
		}
	}
	rm.state.CurrentVersion = rm.state.PreviousVersion
	rm.state.BootAttempts = 0
	return rm.saveStateLocked()
}

func (rm *RollbackManager) loadState() error {
	data, err := os.ReadFile(rm.statePath())
	if errors.Is(err, os.ErrNotExist) {
		return rm.saveStateLocked()
	}
	if err != nil {
		return err
	}
	if len(bytes.TrimSpace(data)) == 0 {
		return nil
	}
	if err := json.Unmarshal(data, &rm.state); err != nil {
		return err
	}
	if rm.state.MaxBootAttempts <= 0 {
		rm.state.MaxBootAttempts = 3
	}
	return nil
}

func (rm *RollbackManager) saveStateLocked() error {
	data, err := json.MarshalIndent(rm.state, "", "  ")
	if err != nil {
		return err
	}
	tmp, err := os.CreateTemp(rm.rootDir, ".state-*.json")
	if err != nil {
		return err
	}
	tmpName := tmp.Name()
	cleanup := true
	defer func() {
		if cleanup {
			_ = os.Remove(tmpName)
		}
	}()

	if _, err := tmp.Write(data); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Sync(); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	if err := os.Rename(tmpName, rm.statePath()); err != nil {
		return err
	}
	cleanup = false
	return nil
}

func copyFileAtomic(src, dst string, mode os.FileMode) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()

	if err := os.MkdirAll(filepath.Dir(dst), 0o700); err != nil {
		return err
	}
	tmp, err := os.CreateTemp(filepath.Dir(dst), ".slot-*")
	if err != nil {
		return err
	}
	tmpName := tmp.Name()
	cleanup := true
	defer func() {
		if cleanup {
			_ = os.Remove(tmpName)
		}
	}()

	if _, err := io.Copy(tmp, in); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Chmod(mode); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Sync(); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	if err := os.Rename(tmpName, dst); err != nil {
		return err
	}
	cleanup = false
	return nil
}
