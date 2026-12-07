package vault

import (
	"context"
	"errors"
	"sync"
	"time"
)

var (
	ErrTokenNotFound = errors.New("token not found in vault")
	ErrUserDenied    = errors.New("user denied token request")
)

// ProviderStatus describes whether a service credential is available without exposing the secret.
type ProviderStatus struct {
	Provider    string    `json:"provider"`
	Connected   bool      `json:"connected"`
	Scopes      []string  `json:"scopes,omitempty"`
	EnvVarName  string    `json:"env_var_name,omitempty"`
	UpdatedAt   time.Time `json:"updated_at,omitempty"`
	HealthNote  string    `json:"health_note,omitempty"`
}

// CapabilityManifest is injected into every agent session so agents always know what access they have.
type CapabilityManifest struct {
	GeneratedAt time.Time        `json:"generated_at"`
	Providers   []ProviderStatus `json:"providers"`
	Tools       []string         `json:"tools"`
}

// TokenRequest triggers a Manus-style in-app overlay sheet for the user to paste a credential.
type TokenRequest struct {
	RequestID  string   `json:"request_id"`
	Provider   string   `json:"provider"`
	EnvVarName string   `json:"env_var_name"`
	Reason     string   `json:"reason"`
	Scopes     []string `json:"scopes,omitempty"`
}

// VaultStore persists encrypted credentials and builds live CapabilityManifest snapshots.
type VaultStore interface {
	SetToken(ctx context.Context, provider, envVar, secret string, scopes []string) error
	GetEnvMap(ctx context.Context, providers []string) (map[string]string, error)
	Manifest(ctx context.Context) (CapabilityManifest, error)
	RequestTokenOverlay(ctx context.Context, req TokenRequest) error
}

// MemoryVault is an in-memory stub for testing and local bridge wiring.
type MemoryVault struct {
	mu      sync.RWMutex
	secrets map[string]storedSecret
}

type storedSecret struct {
	envVar    string
	secret    string
	scopes    []string
	updatedAt time.Time
}

func NewMemoryVault() *MemoryVault {
	return &MemoryVault{secrets: make(map[string]storedSecret)}
}

func (m *MemoryVault) SetToken(_ context.Context, provider, envVar, secret string, scopes []string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.secrets[provider] = storedSecret{
		envVar:    envVar,
		secret:    secret,
		scopes:    append([]string(nil), scopes...),
		updatedAt: time.Now().UTC(),
	}
	return nil
}

func (m *MemoryVault) GetEnvMap(_ context.Context, providers []string) (map[string]string, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	out := make(map[string]string)
	for _, p := range providers {
		if s, ok := m.secrets[p]; ok && s.secret != "" && s.envVar != "" {
			out[s.envVar] = s.secret
		}
	}
	return out, nil
}

func (m *MemoryVault) Manifest(_ context.Context) (CapabilityManifest, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	statuses := make([]ProviderStatus, 0, len(m.secrets))
	for p, s := range m.secrets {
		statuses = append(statuses, ProviderStatus{
			Provider:   p,
			Connected:  s.secret != "",
			Scopes:     append([]string(nil), s.scopes...),
			EnvVarName: s.envVar,
			UpdatedAt:  s.updatedAt,
		})
	}
	return CapabilityManifest{
		GeneratedAt: time.Now().UTC(),
		Providers:   statuses,
		Tools:       []string{"obscura-mcp", "orchestrator-bus", "termux-bridge"},
	}, nil
}
