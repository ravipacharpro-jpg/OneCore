package autoupdate

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// AutoUpdateHandler serves HTTP endpoints for checking, applying, and rolling back tracked binaries.
type AutoUpdateHandler struct {
	DataDir string
}

// RegisterAutoUpdateRoutes registers /api/autoupdate/check, /api/autoupdate/apply, and /api/autoupdate/rollback.
func RegisterAutoUpdateRoutes(mux *http.ServeMux, dataDir string) {
	h := &AutoUpdateHandler{DataDir: dataDir}
	mux.HandleFunc("/api/autoupdate/check", h.HandleCheck)
	mux.HandleFunc("/api/autoupdate/apply", h.HandleApply)
	mux.HandleFunc("/api/autoupdate/rollback", h.HandleRollback)
}

type checkRequest struct {
	Binary            string `json:"binary"`
	Owner             string `json:"owner"`
	Repo              string `json:"repo"`
	CurrentVersion    string `json:"current_version"`
	IncludePrerelease bool   `json:"include_prerelease"`
}

type checkResult struct {
	Binary         string        `json:"binary"`
	Owner          string        `json:"owner"`
	Repo           string        `json:"repo"`
	CurrentVersion string        `json:"current_version,omitempty"`
	LatestVersion  string        `json:"latest_version,omitempty"`
	UpdateAvail    bool          `json:"update_available"`
	Asset          *ReleaseAsset `json:"asset,omitempty"`
	Error          string        `json:"error,omitempty"`
}

type applyRequest struct {
	Binary            string `json:"binary"`
	Owner             string `json:"owner"`
	Repo              string `json:"repo"`
	ExpectedSHA256    string `json:"expected_sha256"`
	IncludePrerelease bool   `json:"include_prerelease"`
}

type rollbackRequest struct {
	Binary string `json:"binary"`
}

// HandleCheck handles GET/POST /api/autoupdate/check for one or all tracked binaries.
func (h *AutoUpdateHandler) HandleCheck(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet && r.Method != http.MethodPost {
		writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"success": false, "error": "method not allowed"})
		return
	}

	var req checkRequest
	if r.Method == http.MethodPost && r.Body != nil {
		_ = json.NewDecoder(r.Body).Decode(&req)
	}
	if q := strings.TrimSpace(r.URL.Query().Get("binary")); q != "" {
		req.Binary = q
	}
	if q := strings.TrimSpace(r.URL.Query().Get("owner")); q != "" {
		req.Owner = q
	}
	if q := strings.TrimSpace(r.URL.Query().Get("repo")); q != "" {
		req.Repo = q
	}
	if q := strings.TrimSpace(r.URL.Query().Get("current_version")); q != "" {
		req.CurrentVersion = q
	}
	if r.URL.Query().Get("include_prerelease") == "true" {
		req.IncludePrerelease = true
	}

	var targets []TrackedBinary
	if req.Binary != "" {
		tb, ok := LookupTrackedBinary(req.Binary)
		if !ok {
			writeJSON(w, http.StatusBadRequest, map[string]any{"success": false, "error": ErrUnknownBinary.Error()})
			return
		}
		if req.Owner != "" {
			tb.Owner = req.Owner
		}
		if req.Repo != "" {
			tb.Repo = req.Repo
		}
		targets = []TrackedBinary{tb}
	} else {
		targets = DefaultTrackedBinaries()
	}

	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()

	results := make([]checkResult, 0, len(targets))
	for _, tb := range targets {
		res := checkResult{
			Binary:         tb.Name,
			Owner:          tb.Owner,
			Repo:           tb.Repo,
			CurrentVersion: req.CurrentVersion,
		}
		rm, rmErr := h.rollbackManager(tb)
		if rmErr != nil {
			res.Error = rmErr.Error()
			results = append(results, res)
			continue
		}
		if res.CurrentVersion == "" {
			res.CurrentVersion = rm.state.CurrentVersion
		}
		checker := NewReleaseChecker(tb.Owner, tb.Repo, res.CurrentVersion)
		checker.IncludePrerelease = req.IncludePrerelease
		if tb.AssetPattern != "" {
			checker.AssetPattern = tb.AssetPattern
		}
		rel, asset, err := checker.CheckLatest(ctx, rm.IsQuarantined)
		if err != nil {
			if !errors.Is(err, ErrNoUpdate) {
				res.Error = err.Error()
			}
			results = append(results, res)
			continue
		}
		res.LatestVersion = rel.TagName
		res.UpdateAvail = true
		res.Asset = asset
		results = append(results, res)
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"success": true,
		"results": results,
	})
}

// HandleApply handles POST /api/autoupdate/apply to download, canary-validate, and commit an update.
func (h *AutoUpdateHandler) HandleApply(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"success": false, "error": "method not allowed"})
		return
	}

	var req applyRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"success": false, "error": "invalid json payload"})
		return
	}
	tb, ok := LookupTrackedBinary(req.Binary)
	if !ok {
		writeJSON(w, http.StatusBadRequest, map[string]any{"success": false, "error": ErrUnknownBinary.Error()})
		return
	}
	if req.Owner != "" {
		tb.Owner = req.Owner
	}
	if req.Repo != "" {
		tb.Repo = req.Repo
	}

	rm, err := h.rollbackManager(tb)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"success": false, "error": err.Error()})
		return
	}

	ctx, cancel := context.WithTimeout(r.Context(), 3*time.Minute)
	defer cancel()

	checker := NewReleaseChecker(tb.Owner, tb.Repo, rm.state.CurrentVersion)
	checker.IncludePrerelease = req.IncludePrerelease
	if tb.AssetPattern != "" {
		checker.AssetPattern = tb.AssetPattern
	}
	rel, asset, err := checker.CheckLatest(ctx, rm.IsQuarantined)
	if err != nil {
		status := http.StatusBadGateway
		if errors.Is(err, ErrNoUpdate) {
			status = http.StatusOK
			writeJSON(w, status, map[string]any{
				"success": true,
				"binary":  tb.Name,
				"updated": false,
				"version": rm.state.CurrentVersion,
				"message": "already up to date",
			})
			return
		}
		writeJSON(w, status, map[string]any{"success": false, "error": err.Error()})
		return
	}

	stagingDir := filepath.Join(h.rootDir(tb.Name), "staging")
	stagingPath := filepath.Join(stagingDir, tb.BinaryName+"-"+rel.TagName)
	defer os.Remove(stagingPath)

	expectedSHA := req.ExpectedSHA256
	if expectedSHA == "" {
		expectedSHA = asset.SHA256
	}
	if err := checker.DownloadAndVerify(ctx, asset, stagingPath, expectedSHA); err != nil {
		writeJSON(w, http.StatusBadGateway, map[string]any{"success": false, "error": err.Error()})
		return
	}

	canary := canaryForBinary(tb)
	if err := canary.Validate(ctx, stagingPath); err != nil {
		writeJSON(w, http.StatusUnprocessableEntity, map[string]any{"success": false, "error": err.Error()})
		return
	}

	if err := rm.Commit(stagingPath, rel.TagName); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"success": false, "error": err.Error()})
		return
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"success": true,
		"binary":  tb.Name,
		"updated": true,
		"version": rel.TagName,
		"path":    rm.CurrentBinary(),
	})
}

// HandleRollback handles POST /api/autoupdate/rollback to restore the previous slot for a tracked binary.
func (h *AutoUpdateHandler) HandleRollback(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSON(w, http.StatusMethodNotAllowed, map[string]any{"success": false, "error": "method not allowed"})
		return
	}

	var req rollbackRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"success": false, "error": "invalid json payload"})
		return
	}
	tb, ok := LookupTrackedBinary(req.Binary)
	if !ok {
		writeJSON(w, http.StatusBadRequest, map[string]any{"success": false, "error": ErrUnknownBinary.Error()})
		return
	}

	rm, err := h.rollbackManager(tb)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"success": false, "error": err.Error()})
		return
	}
	if err := rm.Rollback(); err != nil {
		status := http.StatusInternalServerError
		if errors.Is(err, ErrNoRollbackSlot) {
			status = http.StatusConflict
		}
		writeJSON(w, status, map[string]any{"success": false, "error": err.Error()})
		return
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"success":       true,
		"binary":        tb.Name,
		"version":       rm.state.CurrentVersion,
		"restored_path": rm.CurrentBinary(),
	})
}

func (h *AutoUpdateHandler) rootDir(binary string) string {
	base := h.DataDir
	if base == "" {
		home, _ := os.UserHomeDir()
		base = filepath.Join(home, ".chitti", "autoupdate")
	}
	return filepath.Join(base, binary)
}

func (h *AutoUpdateHandler) rollbackManager(tb TrackedBinary) (*RollbackManager, error) {
	return NewRollbackManager(h.rootDir(tb.Name), tb.BinaryName)
}

func canaryForBinary(tb TrackedBinary) *SandboxCanary {
	if len(tb.CanaryArgs) == 0 {
		return NewSandboxCanary()
	}
	return &SandboxCanary{
		Timeout: 10 * time.Second,
		Probes: []CanaryProbe{
			{Args: tb.CanaryArgs},
		},
	}
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}
