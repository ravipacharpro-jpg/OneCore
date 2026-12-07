package handlers

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"strings"

	"gemini-server/pkg/obscura"
	"gemini-server/pkg/orchestrator"
	"gemini-server/pkg/vault"
)

// VaultBackend is the subset of vault.VaultStore needed by Chitti's HTTP routes.
// Both *vault.MemoryVault and full vault.VaultStore implementations satisfy it.
type VaultBackend interface {
	SetToken(ctx context.Context, provider, envVar, secret string, scopes []string) error
	Manifest(ctx context.Context) (vault.CapabilityManifest, error)
}

// ChittiDeps holds the Chitti subsystem dependencies wired into the HTTP mux.
type ChittiDeps struct {
	Bus     orchestrator.OrchestratorBus
	Vault   VaultBackend
	Obscura *obscura.Manager
}

type chittiHandler struct {
	bus     orchestrator.OrchestratorBus
	vault   VaultBackend
	obscura *obscura.Manager
}

// RegisterChittiRoutes mounts Chitti's orchestrator, token vault, and obscura
// endpoints onto mux. Nil Vault or Obscura dependencies fall back to safe defaults.
func RegisterChittiRoutes(mux *http.ServeMux, deps ChittiDeps) {
	if deps.Vault == nil {
		deps.Vault = vault.NewMemoryVault()
	}
	if deps.Obscura == nil {
		deps.Obscura = obscura.NewManager(obscura.DefaultConfig())
	}

	ch := &chittiHandler{
		bus:     deps.Bus,
		vault:   deps.Vault,
		obscura: deps.Obscura,
	}

	mux.HandleFunc("/api/orchestrator/sessions", ch.handleOrchestratorSessions)
	mux.HandleFunc("/api/orchestrator/send", ch.handleOrchestratorSend)
	mux.HandleFunc("/api/vault/tokens", ch.handleVaultTokens)
	mux.HandleFunc("/api/vault/capabilities", ch.handleVaultCapabilities)
	mux.HandleFunc("/api/obscura/status", ch.handleObscuraStatus)
}

func (ch *chittiHandler) handleOrchestratorSessions(w http.ResponseWriter, r *http.Request) {
	switch r.Method {
	case http.MethodGet:
		if ch.bus == nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{
				"sessions":  []orchestrator.SessionInfo{},
				"bus_ready": false,
			})
			return
		}
		q := r.URL.Query()
		filter := orchestrator.SessionFilter{
			Agent: orchestrator.AgentKind(strings.TrimSpace(q.Get("agent"))),
			State: orchestrator.SessionState(strings.TrimSpace(q.Get("state"))),
			Cwd:   strings.TrimSpace(q.Get("cwd")),
		}
		sessions, err := ch.bus.ListSessions(r.Context(), filter)
		if err != nil {
			writeOrchestratorError(w, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"sessions":  sessions,
			"bus_ready": true,
		})

	case http.MethodPost:
		if ch.bus == nil {
			writeJSON(w, http.StatusServiceUnavailable, map[string]string{
				"error": "orchestrator bus not configured",
			})
			return
		}
		var cfg orchestrator.SessionConfig
		if err := json.NewDecoder(r.Body).Decode(&cfg); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid JSON body"})
			return
		}
		sess, err := ch.bus.Open(r.Context(), cfg)
		if err != nil {
			writeOrchestratorError(w, err)
			return
		}
		info, err := sess.Info(r.Context())
		if err != nil {
			writeOrchestratorError(w, err)
			return
		}
		writeJSON(w, http.StatusCreated, info)

	default:
		writeJSON(w, http.StatusMethodNotAllowed, map[string]string{"error": "method not allowed"})
	}
}

type orchestratorSendRequest struct {
	SessionID string `json:"session_id"`
	orchestrator.PromptRequest
}

func (ch *chittiHandler) handleOrchestratorSend(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSON(w, http.StatusMethodNotAllowed, map[string]string{"error": "method not allowed"})
		return
	}
	if ch.bus == nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]string{
			"error": "orchestrator bus not configured",
		})
		return
	}

	var req orchestratorSendRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid JSON body"})
		return
	}
	req.SessionID = strings.TrimSpace(req.SessionID)
	if req.SessionID == "" {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "session_id is required"})
		return
	}

	resp, err := ch.bus.Prompt(r.Context(), req.SessionID, req.PromptRequest)
	if err != nil {
		writeOrchestratorError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, resp)
}

type setVaultTokenRequest struct {
	Provider   string   `json:"provider"`
	EnvVarName string   `json:"env_var_name"`
	Secret     string   `json:"secret"`
	Scopes     []string `json:"scopes,omitempty"`
}

func (ch *chittiHandler) handleVaultTokens(w http.ResponseWriter, r *http.Request) {
	switch r.Method {
	case http.MethodGet:
		manifest, err := ch.vault.Manifest(r.Context())
		if err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]string{"error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"providers": manifest.Providers,
		})

	case http.MethodPost:
		var req setVaultTokenRequest
		if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid JSON body"})
			return
		}
		req.Provider = strings.TrimSpace(req.Provider)
		req.EnvVarName = strings.TrimSpace(req.EnvVarName)
		if req.Provider == "" || req.EnvVarName == "" || req.Secret == "" {
			writeJSON(w, http.StatusBadRequest, map[string]string{
				"error": "provider, env_var_name, and secret are required",
			})
			return
		}
		if err := ch.vault.SetToken(r.Context(), req.Provider, req.EnvVarName, req.Secret, req.Scopes); err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]string{"error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"success":  true,
			"provider": req.Provider,
		})

	default:
		writeJSON(w, http.StatusMethodNotAllowed, map[string]string{"error": "method not allowed"})
	}
}

func (ch *chittiHandler) handleVaultCapabilities(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSON(w, http.StatusMethodNotAllowed, map[string]string{"error": "method not allowed"})
		return
	}
	manifest, err := ch.vault.Manifest(r.Context())
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, manifest)
}

func (ch *chittiHandler) handleObscuraStatus(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSON(w, http.StatusMethodNotAllowed, map[string]string{"error": "method not allowed"})
		return
	}
	status := ch.obscura.Health(r.Context())
	writeJSON(w, http.StatusOK, status)
}

func writeOrchestratorError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, orchestrator.ErrSessionNotFound):
		writeJSON(w, http.StatusNotFound, map[string]string{"error": err.Error()})
	case errors.Is(err, orchestrator.ErrAgentUnavailable), errors.Is(err, orchestrator.ErrNoRouteAvailable):
		writeJSON(w, http.StatusServiceUnavailable, map[string]string{"error": err.Error()})
	case errors.Is(err, orchestrator.ErrNotImplemented):
		writeJSON(w, http.StatusNotImplemented, map[string]string{"error": err.Error()})
	default:
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": err.Error()})
	}
}
