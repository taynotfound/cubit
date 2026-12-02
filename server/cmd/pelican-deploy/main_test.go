package main

import (
	"context"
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
	mu           sync.Mutex
	state        string
	remoteExists bool
	backupExists bool
	written      []byte
	writeStatus  int
	calls        []string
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
			switch body.Signal {
			case "stop":
				f.state = "offline"
			case "start":
				f.state = "running"
			}
			w.WriteHeader(http.StatusNoContent)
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
				f.remoteExists = false
				f.backupExists = true
			case op.From == "cubit-leaderboard.previous" && op.To == "cubit-leaderboard" && f.backupExists:
				f.backupExists = false
				f.remoteExists = true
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
			if r.URL.Query().Get("file") != "/cubit-leaderboard" {
				http.Error(w, "wrong file", http.StatusBadRequest)
				return
			}
			data, _ := io.ReadAll(r.Body)
			f.written = data
			f.remoteExists = true
			w.WriteHeader(http.StatusNoContent)
		case strings.HasSuffix(r.URL.Path, "/files/chmod"):
			var body struct {
				Root  string
				Files []struct{ File, Mode string }
			}
			if err := json.NewDecoder(r.Body).Decode(&body); err != nil || len(body.Files) != 1 || body.Files[0].Mode != "755" {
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
				}
			}
			w.WriteHeader(http.StatusNoContent)
		default:
			http.NotFound(w, r)
		}
	}
}

func newTestDeployer(t *testing.T, fake *fakePelican, writeStatus int) (*deployer, *httptest.Server, *httptest.Server) {
	t.Helper()
	fake.state = "running"
	fake.remoteExists = true
	fake.writeStatus = writeStatus
	panel := httptest.NewServer(fake.handler())
	health := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"ok":true}`))
	}))
	t.Cleanup(panel.Close)
	t.Cleanup(health.Close)
	binary := filepath.Join(t.TempDir(), "cubit-leaderboard")
	if err := os.WriteFile(binary, []byte("new binary"), 0o755); err != nil {
		t.Fatal(err)
	}
	cfg := config{
		panelURL:   panel.URL,
		token:      "test-token",
		server:     "test",
		binaryPath: binary,
		remotePath: "cubit-leaderboard",
		healthURL:  health.URL,
	}
	return newDeployer(cfg), panel, health
}

func TestDeployUploadsAndRestarts(t *testing.T) {
	fake := &fakePelican{}
	d, _, _ := newTestDeployer(t, fake, 0)
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	if err := d.run(ctx); err != nil {
		t.Fatal(err)
	}
	if string(fake.written) != "new binary" {
		t.Fatalf("uploaded %q", fake.written)
	}
	if fake.state != "running" || !fake.remoteExists || fake.backupExists {
		t.Fatalf("final state=%s remote=%v backup=%v", fake.state, fake.remoteExists, fake.backupExists)
	}
	joined := strings.Join(fake.calls, "\n")
	for _, want := range []string{"POST /api/client/servers/test/power", "PUT /api/client/servers/test/files/rename", "POST /api/client/servers/test/files/write", "POST /api/client/servers/test/files/chmod", "POST /api/client/servers/test/files/delete"} {
		if !strings.Contains(joined, want) {
			t.Errorf("missing %s in calls:\n%s", want, joined)
		}
	}
}

func TestDeployRollsBackWhenUploadFails(t *testing.T) {
	fake := &fakePelican{}
	d, _, _ := newTestDeployer(t, fake, http.StatusInternalServerError)
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	if err := d.run(ctx); err == nil {
		t.Fatal("expected upload failure")
	}
	if fake.state != "running" || !fake.remoteExists || fake.backupExists {
		t.Fatalf("after rollback state=%s remote=%v backup=%v", fake.state, fake.remoteExists, fake.backupExists)
	}
	joined := strings.Join(fake.calls, "\n")
	if !strings.Contains(joined, "PUT /api/client/servers/test/files/rename") {
		t.Fatalf("rollback did not rename the backup back:\n%s", joined)
	}
}

func TestLoadConfigRequiresToken(t *testing.T) {
	t.Setenv("PELICAN_TOKEN", "")
	t.Setenv("PELICAN_URL", "")
	t.Setenv("PELICAN_SERVER", "")
	t.Setenv("PELICAN_BINARY_PATH", "")
	t.Setenv("PELICAN_REMOTE_PATH", "")
	t.Setenv("CUBIT_HEALTH_URL", "")
	if _, err := loadConfig(false); err == nil {
		t.Fatal("expected missing-token error")
	}
	if _, err := loadConfig(true); err != nil {
		t.Fatalf("dry-run config without token: %v", err)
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
