// Package orchestrator defines Chitti's Unified Cross-Agent Control Bus.
//
// It provides a single interface for the primary voice/chat agent to open,
// prompt, read, subscribe to, and abort sessions across Claude Code, OpenCode,
// Codex, DeepSeek Harness (DSH), Antigravity (Agy), and on-device LocalLLM,
// while supporting cloud-first hybrid session routing.
package orchestrator

import (
	"context"
	"errors"
	"time"
)

// AgentKind identifies a backend agent managed by agy_ide_bridge.
type AgentKind string

const (
	AgentClaude   AgentKind = "claude"
	AgentOpenCode AgentKind = "opencode"
	AgentCodex    AgentKind = "codex"
	AgentDSH      AgentKind = "dsh"
	AgentAgy      AgentKind = "agy"
	AgentLocalLLM AgentKind = "localllm"
)

// RoutingPolicy controls how the orchestrator selects between cloud-hosted
// agents/providers and local/on-device runtimes.
type RoutingPolicy string

const (
	RouteCloudFirst RoutingPolicy = "cloud_first"
	RouteCloudOnly  RoutingPolicy = "cloud_only"
	RouteLocalOnly  RoutingPolicy = "local_only"
	RouteAuto       RoutingPolicy = "auto"
)

// SessionState mirrors the lifecycle states reported across bridge agents.
type SessionState string

const (
	StateIdle    SessionState = "idle"
	StateWorking SessionState = "working"
	StateWaiting SessionState = "waiting"
	StateDone    SessionState = "done"
	StateError   SessionState = "error"
	StateStopped SessionState = "stopped"
)

var (
	// ErrSessionNotFound is returned when a session ID is not registered.
	ErrSessionNotFound = errors.New("orchestrator: session not found")
	// ErrAgentUnavailable is returned when the requested agent is disabled or offline.
	ErrAgentUnavailable = errors.New("orchestrator: agent unavailable")
	// ErrNoRouteAvailable is returned when neither cloud nor local backends satisfy the policy.
	ErrNoRouteAvailable = errors.New("orchestrator: no route available")
	// ErrNotImplemented is returned by stubbed adapter/bus operations.
	ErrNotImplemented = errors.New("orchestrator: not implemented")
)

// SessionConfig describes parameters for opening or resuming a cross-agent session.
type SessionConfig struct {
	// Agent optionally pins a specific backend; empty lets the router choose.
	Agent AgentKind `json:"agent,omitempty"`
	// ResumeID optionally resumes an existing native session/thread/conversation ID.
	ResumeID string `json:"resume_id,omitempty"`
	// Cwd is the workspace directory for the session.
	Cwd string `json:"cwd,omitempty"`
	// Model optionally overrides the backend's default model.
	Model string `json:"model,omitempty"`
	// Routing controls cloud-first vs local-only placement (defaults to RouteCloudFirst).
	Routing RoutingPolicy `json:"routing,omitempty"`
	// Metadata carries backend-specific options (e.g., permission_mode, crew).
	Metadata map[string]string `json:"metadata,omitempty"`
}

// RouteDecision records how a session was placed by the hybrid router.
type RouteDecision struct {
	Agent        AgentKind     `json:"agent"`
	Policy       RoutingPolicy `json:"policy"`
	IsLocal      bool          `json:"is_local"`
	FallbackUsed bool          `json:"fallback_used,omitempty"`
	Reason       string        `json:"reason,omitempty"`
}

// SessionInfo summarizes the state and placement of an AgentSession.
type SessionInfo struct {
	ID        string        `json:"id"`
	NativeID  string        `json:"native_id,omitempty"`
	Agent     AgentKind     `json:"agent"`
	Cwd       string        `json:"cwd,omitempty"`
	Model     string        `json:"model,omitempty"`
	State     SessionState  `json:"state"`
	Route     RouteDecision `json:"route"`
	CreatedAt time.Time     `json:"created_at"`
	UpdatedAt time.Time     `json:"updated_at"`
}

// PromptRequest is a normalized turn dispatch to any AgentSession.
type PromptRequest struct {
	Text          string            `json:"text"`
	SystemContext string            `json:"system_context,omitempty"`
	Attachments   []string          `json:"attachments,omitempty"`
	Model         string            `json:"model,omitempty"`
	Checkpoint    bool              `json:"checkpoint,omitempty"`
	Metadata      map[string]string `json:"metadata,omitempty"`
}

// PromptResponse acknowledges turn submission and returns the turn identifier if available.
type PromptResponse struct {
	SessionID string `json:"session_id"`
	TurnID    string `json:"turn_id,omitempty"`
	Accepted  bool   `json:"accepted"`
}

// Message is a normalized conversation item returned by ReadMessages.
type Message struct {
	ID        string    `json:"id"`
	Role      string    `json:"role"` // "user", "assistant", "tool", "system"
	Text      string    `json:"text"`
	CreatedAt time.Time `json:"created_at"`
}

// Event is a normalized streaming update emitted by an AgentSession.
type Event struct {
	SessionID string       `json:"session_id"`
	Agent     AgentKind    `json:"agent"`
	Kind      string       `json:"kind"` // "delta", "step", "attention", "done", "error"
	State     SessionState `json:"state,omitempty"`
	Text      string       `json:"text,omitempty"`
	Timestamp time.Time    `json:"timestamp"`
}

// SessionFilter narrows ListSessions queries.
type SessionFilter struct {
	Agent AgentKind    `json:"agent,omitempty"`
	State SessionState `json:"state,omitempty"`
	Cwd   string       `json:"cwd,omitempty"`
}

// AgentSession is the unified handle for a single conversation on any backend.
type AgentSession interface {
	ID() string
	Agent() AgentKind
	Info(ctx context.Context) (SessionInfo, error)
	Prompt(ctx context.Context, req PromptRequest) (PromptResponse, error)
	ReadMessages(ctx context.Context, limit int, beforeCursor string) ([]Message, error)
	Subscribe(ctx context.Context) (<-chan Event, error)
	Abort(ctx context.Context) error
	Close() error
}

// Adapter connects a concrete bridge manager (claude, opencode, codex, dsh, hub, localllm)
// to the orchestrator Registry.
type Adapter interface {
	Agent() AgentKind
	Available(ctx context.Context) bool
	IsLocal() bool
	Open(ctx context.Context, cfg SessionConfig) (AgentSession, error)
}

// Registry manages backend adapters and active AgentSession instances.
type Registry interface {
	RegisterAdapter(adapter Adapter) error
	Adapter(agent AgentKind) (Adapter, bool)
	Adapters() []Adapter
	RegisterSession(session AgentSession) error
	UnregisterSession(id string) error
	GetSession(id string) (AgentSession, error)
	ListSessions(ctx context.Context, filter SessionFilter) ([]SessionInfo, error)
}

// OrchestratorBus is the Unified Cross-Agent Control Bus used by the primary
// voice/chat agent and HTTP/WebSocket handlers to coordinate worker sessions.
type OrchestratorBus interface {
	Registry() Registry
	Route(ctx context.Context, cfg SessionConfig) (RouteDecision, error)
	Open(ctx context.Context, cfg SessionConfig) (AgentSession, error)
	Prompt(ctx context.Context, sessionID string, req PromptRequest) (PromptResponse, error)
	Read(ctx context.Context, sessionID string, limit int, beforeCursor string) ([]Message, error)
	ListSessions(ctx context.Context, filter SessionFilter) ([]SessionInfo, error)
	Abort(ctx context.Context, sessionID string) error
}
