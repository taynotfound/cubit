package main

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

type fakePelican struct {
	mu            sync.Mutex
	state         string
	remoteExists  bool
	backupExists  bool
	stagingExists bool
	currentData   []byte
	backupData    []byte
	stagingData   []byte
	writeStatus   int
	healthy       bool
	healthBuild   string
	breakNewBuild bool
	backupStatus  int
	backupUUID    string
	backupName    string
	adminStatus   int
	statsStatus   int
	signals       []string
	calls         []string
}

func (f *fakePelican) handler() http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer test-token" {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		f.mu.Lock()
		defer f.mu.Unlock()
		f.calls = append(f.calls, r.Method+" "+r.URL.Path)
		switch {
		case r.URL.Path == "/api/client/servers/test/resources":
			_ = json.NewEncoder(w).Encode(map[string]any{"attributes": map[string]string{"current_state": f.state}})
		case strings.HasSuffix(r.URL.Path, "/power"):
			var body struct{ Signal string }
			if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
				http.Error(w, "bad power", http.StatusBadRequest)
				return
			}
			f.signals = append(f.signals, body.Signal)
			switch body.Signal {
			case "stop":
				f.state = "offline"
			case "start":
				f.state = "running"
				f.healthy = true
			case "restart":
				f.state = "starting"
				if f.breakNewBuild {
					f.healthy = false
					f.healthBuild = "old-build"
				} else {
					f.healthy = true
					f.healthBuild = "test-build"
				}
			}
			w.WriteHeader(http.StatusNoContent)
		case r.URL.Path == "/api/client/servers/test/backups" && r.Method == http.MethodPost:
			if f.backupStatus != 0 {
				http.Error(w, "no backup permission", f.backupStatus)
				return
			}
			var body struct {
				Name     string `json:"name"`
				IsLocked bool   `json:"is_locked"`
			}
			if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
				http.Error(w, "bad backup", http.StatusBadRequest)
				return
			}
			f.backupUUID, f.backupName = "backup-1", body.Name
			_ = json.NewEncoder(w).Encode(map[string]any{"attributes": map[string]any{
				"uuid": f.backupUUID, "name": body.Name, "is_successful": false, "is_locked": body.IsLocked, "completed_at": nil,
			}})
		case r.URL.Path == "/api/client/servers/test/backups/backup-1" && r.Method == http.MethodGet:
			if f.backupUUID == "" {
				http.NotFound(w, r)
				return
			}
			_ = json.NewEncoder(w).Encode(map[string]any{"attributes": map[string]any{
				"uuid": f.backupUUID, "name": f.backupName, "is_successful": true, "is_locked": false, "completed_at": "2026-12-02T00:00:00Z",
			}})
		case r.URL.Path == "/api/client/servers/test/backups" && r.Method == http.MethodGet:
			_ = json.NewEncoder(w).Encode(map[string]any{"data": []any{}})
		case strings.HasSuffix(r.URL.Path, "/files/rename"):
			var body struct {
				Root  string
				Files []struct{ From, To string }
			}
			if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.Root != "/" || len(body.Files) != 1 {
				http.Error(w, "bad rename", http.StatusBadRequest)
				return
			}
			op := body.Files[0]
			switch {
			case op.From == "cubit-leaderboard" && op.To == "cubit-leaderboard.previous" && f.remoteExists:
				f.backupData = append([]byte(nil), f.currentData...)
				f.remoteExists = false
				f.backupExists = true
			case op.From == "cubit-leaderboard.previous" && op.To == "cubit-leaderboard" && f.backupExists:
				f.currentData = append([]byte(nil), f.backupData...)
				f.remoteExists = true
				f.backupExists = false
			case op.From == "cubit-leaderboard.new" && op.To == "cubit-leaderboard" && f.stagingExists:
				f.currentData = append([]byte(nil), f.stagingData...)
				f.remoteExists = true
				f.stagingExists = false
			default:
				http.Error(w, "missing file", http.StatusNotFound)
				return
			}
			w.WriteHeader(http.StatusNoContent)
		case strings.HasSuffix(r.URL.Path, "/files/write"):
			if f.writeStatus != 0 {
				http.Error(w, "disk full", f.writeStatus)
				return
			}
			data, _ := io.ReadAll(r.Body)
			switch r.URL.Query().Get("file") {
			case "/cubit-leaderboard.new":
				f.stagingData = data
				f.stagingExists = true
			case "/cubit-leaderboard":
				f.currentData = data
				f.remoteExists = true
			default:
				http.Error(w, "wrong file", http.StatusBadRequest)
				return
			}
			w.WriteHeader(http.StatusNoContent)
		case strings.HasSuffix(r.URL.Path, "/files/chmod"):
			var body struct {
				Root  string
				Files []struct{ File, Mode string }
			}
			if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.Root != "/" || len(body.Files) != 1 || body.Files[0].Mode != "755" {
				http.Error(w, "bad chmod", http.StatusBadRequest)
				return
			}
			w.WriteHeader(http.StatusNoContent)
		case strings.HasSuffix(r.URL.Path, "/files/delete"):
			var body struct {
				Root  string
				Files []string
			}
			if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
				http.Error(w, "bad delete", http.StatusBadRequest)
				return
			}
			for _, name := range body.Files {
				switch name {
				case "cubit-leaderboard":
					f.remoteExists = false
				case "cubit-leaderboard.previous":
					f.backupExists = false
				case "cubit-leaderboard.new":
					f.stagingExists = false
				}
			}
			w.WriteHeader(http.StatusNoContent)
		default:
			http.NotFound(w, r)
		}
	}
}

func newTestDeployer(t *testing.T, fake *fakePelican, writeStatus int) (*deployer, *httptest.Server) {
	t.Helper()
	fake.state = "running"
	fake.remoteExists = true
	fake.currentData = []byte("old binary")
	fake.healthy = true
	fake.healthBuild = "test-build"
	fake.writeStatus = writeStatus
	panel := httptest.NewServer(fake.handler())
	health := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fake.mu.Lock()
		ok, build, adminStatus, statsStatus := fake.healthy, fake.healthBuild, fake.adminStatus, fake.statsStatus
		fake.mu.Unlock()
		switch r.URL.Path {
		case "/admin":
			if adminStatus != 0 {
				http.Error(w, "admin broken", adminStatus)
				return
			}
			_, _ = io.WriteString(w, "admin page")
			return
		case "/v1/stats":
			if statsStatus != 0 {
				http.Error(w, "stats broken", statsStatus)
				return
			}
			_, _ = io.WriteString(w, `{"players":532,"registered":678}`)
			return
		case "/healthz":
		default:
			http.NotFound(w, r)
			return
		}
		if !ok {
			http.Error(w, "not ready", http.StatusServiceUnavailable)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{"ok": true, "build": build})
	}))
	t.Cleanup(panel.Close)
	t.Cleanup(health.Close)
	binary := filepath.Join(t.TempDir(), "cubit-leaderboard")
	if err := os.WriteFile(binary, []byte("new binary"), 0o755); err != nil {
		t.Fatal(err)
	}
	adminSum := sha256.Sum256([]byte("admin page"))
	cfg := config{
		panelURL:   panel.URL,
		token:      "test-token",
		server:     "test",
		binaryPath: binary,
		remotePath: "cubit-leaderboard",
		healthURL:  health.URL + "/healthz",
		build:      "test-build",
		adminURL:   health.URL + "/admin",
		statsURL:   health.URL + "/v1/stats",
		adminSHA:   hex.EncodeToString(adminSum[:]),
	}
	d := newDeployer(cfg)
	d.healthWait = 2 * time.Second
	return d, panel
}

func TestDeployUploadsBeforeRestartAndKeepsOldServerRunning(t *testing.T) {
	fake := &fakePelican{}
	d, _ := newTestDeployer(t, fake, 0)
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	if err := d.run(ctx); err != nil {
		t.Fatal(err)
	}
	if string(fake.currentData) != "new binary" {
		t.Fatalf("uploaded %q", fake.currentData)
	}
	if fake.state != "starting" || !fake.remoteExists || fake.backupExists || fake.stagingExists {
		t.Fatalf("final state=%s remote=%v backup=%v staging=%v", fake.state, fake.remoteExists, fake.backupExists, fake.stagingExists)
	}
	joined := strings.Join(fake.calls, "\n")
	writeAt := strings.Index(joined, "POST /api/client/servers/test/files/write")
	restartAt := strings.Index(joined, "POST /api/client/servers/test/power")
	if writeAt < 0 || restartAt < 0 || writeAt > restartAt {
		t.Fatalf("upload must reach the server before restart:\n%s", joined)
	}
	if strings.Contains(strings.Join(fake.signals, ","), "stop") || len(fake.signals) != 1 || fake.signals[0] != "restart" {
		t.Fatalf("deploy should not stop the old process before the upload:\n%s", joined)
	}
}

func TestDeployCreatesAndWaitsForBackupBeforeTouchingTheLiveBinary(t *testing.T) {
	fake := &fakePelican{}
	d, _ := newTestDeployer(t, fake, 0)
	d.cfg.backupMode = "required"
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	if err := d.run(ctx); err != nil {
		t.Fatal(err)
	}
	joined := strings.Join(fake.calls, "\n")
	backupAt := strings.Index(joined, "POST /api/client/servers/test/backups")
	writeAt := strings.Index(joined, "POST /api/client/servers/test/files/write")
	if backupAt < 0 || writeAt < 0 || backupAt > writeAt {
		t.Fatalf("backup must complete before the binary upload:\n%s", joined)
	}
	if fake.backupName == "" || !strings.HasPrefix(fake.backupName, "cubit-deploy-") {
		t.Fatalf("unexpected backup name %q", fake.backupName)
	}
}

func TestDeployLeavesServerUntouchedWhenBackupFails(t *testing.T) {
	fake := &fakePelican{backupStatus: http.StatusForbidden}
	d, _ := newTestDeployer(t, fake, 0)
	d.cfg.backupMode = "required"
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	if err := d.run(ctx); err == nil || !strings.Contains(err.Error(), "pre-deploy backup") {
		t.Fatalf("expected backup failure, got %v", err)
	}
	if string(fake.currentData) != "old binary" || !fake.remoteExists || fake.backupExists {
		t.Fatalf("failed backup disturbed the live binary: current=%q remote=%v backup=%v", fake.currentData, fake.remoteExists, fake.backupExists)
	}
	joined := strings.Join(fake.calls, "\n")
	if strings.Contains(joined, "/files/write") || strings.Contains(joined, "/power") {
		t.Fatalf("failed backup must not upload or restart:\n%s", joined)
	}
}

func TestDeployAutoBackupContinuesWhenThePanelHasNoBackupCapacity(t *testing.T) {
	fake := &fakePelican{backupStatus: http.StatusBadRequest}
	d, _ := newTestDeployer(t, fake, 0)
	d.cfg.backupMode = "auto"
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	if err := d.run(ctx); err != nil {
		t.Fatalf("auto backup should not block a deploy: %v", err)
	}
	if string(fake.currentData) != "new binary" {
		t.Fatalf("new binary was not deployed: %q", fake.currentData)
	}
}

func TestDeployAcceptsPelicanStartingStateWhenHealthy(t *testing.T) {
	fake := &fakePelican{}
	d, _ := newTestDeployer(t, fake, 0)
	fake.breakNewBuild = false
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	if err := d.run(ctx); err != nil {
		t.Fatalf("healthy deploy failed: %v", err)
	}
	if fake.state != "starting" {
		t.Fatalf("test did not preserve Pelican's starting state: %s", fake.state)
	}
}

func TestDeployLeavesOldServerRunningWhenUploadFails(t *testing.T) {
	fake := &fakePelican{}
	d, _ := newTestDeployer(t, fake, http.StatusInternalServerError)
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	if err := d.run(ctx); err == nil {
		t.Fatal("expected upload failure")
	}
	if string(fake.currentData) != "old binary" || !fake.remoteExists || fake.backupExists {
		t.Fatalf("upload failure disturbed the live binary: current=%q remote=%v backup=%v", fake.currentData, fake.remoteExists, fake.backupExists)
	}
	if strings.Contains(strings.Join(fake.calls, "\n"), "/power") {
		t.Fatalf("upload failure must not stop or restart the server:\n%s", strings.Join(fake.calls, "\n"))
	}
}

func TestDeployRollsBackOnlyWhenNewBuildIsUnhealthy(t *testing.T) {
	fake := &fakePelican{breakNewBuild: true}
	d, _ := newTestDeployer(t, fake, 0)
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	if err := d.run(ctx); err == nil {
		t.Fatal("expected health failure")
	}
	if string(fake.currentData) != "old binary" {
		t.Fatalf("rollback restored %q, want old binary", fake.currentData)
	}
	if !fake.remoteExists || fake.backupExists || fake.stagingExists {
		t.Fatalf("after rollback remote=%v backup=%v staging=%v", fake.remoteExists, fake.backupExists, fake.stagingExists)
	}
	if !fake.healthy || fake.state != "running" {
		t.Fatalf("rollback did not leave the old server healthy: state=%s healthy=%v", fake.state, fake.healthy)
	}
}

func TestDeployRollsBackWhenTheAdminSmokeCheckFails(t *testing.T) {
	fake := &fakePelican{adminStatus: http.StatusInternalServerError}
	d, _ := newTestDeployer(t, fake, 0)
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	if err := d.run(ctx); err == nil || !strings.Contains(err.Error(), "post-deploy smoke") {
		t.Fatalf("expected smoke failure, got %v", err)
	}
	if string(fake.currentData) != "old binary" || !fake.healthy {
		t.Fatalf("smoke failure did not roll back to a healthy old binary: %q healthy=%v", fake.currentData, fake.healthy)
	}
}

func TestLoadConfigRequiresToken(t *testing.T) {
	t.Setenv("PELICAN_TOKEN", "")
	t.Setenv("PELICAN_URL", "")
	t.Setenv("PELICAN_SERVER", "")
	t.Setenv("PELICAN_BINARY_PATH", "")
	t.Setenv("PELICAN_REMOTE_PATH", "")
	t.Setenv("CUBIT_HEALTH_URL", "")
	t.Setenv("CUBIT_BUILD", "")
	t.Setenv("CUBIT_BACKUP", "")
	t.Setenv("CUBIT_BACKUP_KEEP", "")
	if _, err := loadConfig(false); err == nil {
		t.Fatal("expected missing-token error")
	}
	if _, err := loadConfig(true); err != nil {
		t.Fatalf("dry-run config without token: %v", err)
	}
	if cfg, err := loadConfig(true); err != nil || cfg.build != "" {
		t.Fatalf("unexpected build config: %+v %v", cfg, err)
	}
	t.Setenv("CUBIT_BACKUP", "sometimes")
	if _, err := loadConfig(true); err == nil {
		t.Fatal("expected invalid backup mode to be rejected")
	}
}

func TestCleanRemote(t *testing.T) {
	ok := map[string]string{"cubit-leaderboard": "cubit-leaderboard", "/cubit-leaderboard": "cubit-leaderboard"}
	for in, want := range ok {
		got, err := cleanRemote(in)
		if err != nil || got != want {
			t.Errorf("cleanRemote(%q) = %q, %v; want %q", in, got, err, want)
		}
	}
	for _, in := range []string{"", "..", "../cubit", "a/b", `a\b`} {
		if _, err := cleanRemote(in); err == nil {
			t.Errorf("cleanRemote(%q) unexpectedly succeeded", in)
		}
	}
}
