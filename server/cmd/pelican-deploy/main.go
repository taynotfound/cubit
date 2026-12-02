// Command pelican-deploy uploads a built Cubit leaderboard binary to the Pelican
// server, restarts it, and waits for the public health endpoint.
//
// It is deliberately dependency-free so it can run from GitHub Actions with
// only the Go toolchain and the PELICAN_TOKEN secret.
package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/url"
	"os"
	"path"
	"strings"
	"time"
)

const (
	defaultPanel  = "https://panel.taymaerz.de"
	defaultServer = "ca71183a"
	defaultBinary = "cubit-leaderboard"
	defaultHealth = "https://cubit-lb-api.taymaerz.de/healthz"
)

type config struct {
	panelURL   string
	token      string
	server     string
	binaryPath string
	remotePath string
	healthURL  string
}

func loadConfig(allowNoToken bool) (config, error) {
	c := config{
		panelURL:   envOr("PELICAN_URL", defaultPanel),
		token:      strings.TrimSpace(os.Getenv("PELICAN_TOKEN")),
		server:     envOr("PELICAN_SERVER", defaultServer),
		binaryPath: envOr("PELICAN_BINARY_PATH", defaultBinary),
		remotePath: envOr("PELICAN_REMOTE_PATH", defaultBinary),
		healthURL:  envOr("CUBIT_HEALTH_URL", defaultHealth),
	}
	c.panelURL = strings.TrimRight(c.panelURL, "/")
	if c.panelURL == "" {
		return c, errors.New("PELICAN_URL is empty")
	}
	u, err := url.Parse(c.panelURL)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return c, fmt.Errorf("PELICAN_URL must be an http(s) URL, got %q", c.panelURL)
	}
	if !allowNoToken && c.token == "" {
		return c, errors.New("PELICAN_TOKEN is empty; create a Pelican Client API key with file write/power permissions")
	}
	if c.server == "" {
		return c, errors.New("PELICAN_SERVER is empty")
	}
	remote, err := cleanRemote(c.remotePath)
	if err != nil {
		return c, err
	}
	c.remotePath = remote
	if c.healthURL == "" {
		return c, errors.New("CUBIT_HEALTH_URL is empty")
	}
	return c, nil
}

func envOr(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

// cleanRemote keeps this deployer to a single file in the server root. The
// Cubit startup command reads ./cubit-leaderboard, and keeping the target
// explicit avoids accidentally writing outside the server directory.
func cleanRemote(v string) (string, error) {
	v = strings.TrimPrefix(strings.TrimSpace(v), "/")
	if v == "" || v == "." || v == ".." || strings.ContainsAny(v, `/\`) {
		return "", fmt.Errorf("PELICAN_REMOTE_PATH must be a file name in the server root, got %q", v)
	}
	return path.Base(v), nil
}

type deployer struct {
	cfg    config
	api    *apiClient
	health *http.Client
}

func newDeployer(cfg config) *deployer {
	return &deployer{
		cfg:    cfg,
		api:    newAPIClient(cfg),
		health: &http.Client{Timeout: 8 * time.Second},
	}
}

func (d *deployer) run(ctx context.Context) error {
	data, err := os.ReadFile(d.cfg.binaryPath)
	if err != nil {
		return fmt.Errorf("read local binary: %w", err)
	}
	if len(data) == 0 {
		return errors.New("local binary is empty")
	}
	log.Printf("deploying %s (%d bytes) to %s server %s as /%s",
		d.cfg.binaryPath, len(data), d.cfg.panelURL, d.cfg.server, d.cfg.remotePath)

	if err := d.stop(ctx); err != nil {
		return err
	}

	backup := d.cfg.remotePath + ".previous"
	hasBackup := false
	// Clean up an old failed-deploy backup, then preserve the current binary.
	if err := d.api.deleteFile(ctx, backup); err != nil && !isNotFound(err) {
		return fmt.Errorf("remove old backup: %w", err)
	}
	if err := d.api.renameFile(ctx, d.cfg.remotePath, backup); err == nil {
		hasBackup = true
	} else if !isNotFound(err) {
		return fmt.Errorf("back up current binary: %w", err)
	}

	restore := func() {
		if err := d.restore(ctx, hasBackup, backup); err != nil {
			log.Printf("rollback failed: %v", err)
		}
	}

	if err := d.api.writeFile(ctx, d.cfg.remotePath, data); err != nil {
		restore()
		return fmt.Errorf("upload binary: %w", err)
	}
	if err := d.api.chmodFile(ctx, d.cfg.remotePath, "755"); err != nil {
		restore()
		return fmt.Errorf("make binary executable: %w", err)
	}
	if err := d.start(ctx); err != nil {
		restore()
		return fmt.Errorf("start server: %w", err)
	}
	if err := d.waitHealthy(ctx); err != nil {
		restore()
		return fmt.Errorf("health check after deploy: %w", err)
	}

	if hasBackup {
		if err := d.api.deleteFile(ctx, backup); err != nil {
			// The deploy is already healthy; a stale backup is harmless and
			// will be replaced on the next run.
			log.Printf("warning: could not remove backup %s: %v", backup, err)
		}
	}
	log.Printf("deployed successfully; %s is healthy", d.cfg.healthURL)
	return nil
}

func (d *deployer) stop(ctx context.Context) error {
	state, err := d.api.state(ctx)
	if err != nil {
		return fmt.Errorf("read server state: %w", err)
	}
	if state == "offline" || state == "stopped" {
		return nil
	}
	if err := d.api.power(ctx, "stop"); err != nil {
		return fmt.Errorf("send stop: %w", err)
	}
	if err := d.api.waitForState(ctx, 90*time.Second, "offline", "stopped"); err != nil {
		return fmt.Errorf("wait for server to stop: %w", err)
	}
	return nil
}

func (d *deployer) start(ctx context.Context) error {
	if err := d.api.power(ctx, "start"); err != nil {
		return err
	}
	if err := d.api.waitForState(ctx, 120*time.Second, "running"); err != nil {
		return err
	}
	return nil
}

func (d *deployer) waitHealthy(ctx context.Context) error {
	deadline := time.Now().Add(90 * time.Second)
	var last error
	for time.Now().Before(deadline) {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, d.cfg.healthURL, nil)
		if err != nil {
			return err
		}
		req.Header.Set("User-Agent", "cubit-pelican-deploy")
		resp, err := d.health.Do(req)
		if err == nil {
			body, _ := io.ReadAll(io.LimitReader(resp.Body, 2<<10))
			resp.Body.Close()
			if resp.StatusCode == http.StatusOK && bytes.Contains(body, []byte(`"ok":true`)) {
				return nil
			}
			last = fmt.Errorf("health returned %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
		} else {
			last = err
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(2 * time.Second):
		}
	}
	return fmt.Errorf("not healthy after 90s: %v", last)
}

// restore tries to put the previous binary back and start the old server.
// It is best effort: the caller reports the original deployment failure.
func (d *deployer) restore(ctx context.Context, hasBackup bool, backup string) error {
	_ = d.api.power(ctx, "stop")
	_ = d.api.waitForState(ctx, 60*time.Second, "offline", "stopped")
	if hasBackup {
		_ = d.api.deleteFile(ctx, d.cfg.remotePath)
		if err := d.api.renameFile(ctx, backup, d.cfg.remotePath); err != nil {
			return fmt.Errorf("restore previous binary: %w", err)
		}
		if err := d.api.chmodFile(ctx, d.cfg.remotePath, "755"); err != nil {
			return fmt.Errorf("restore executable mode: %w", err)
		}
	}
	if err := d.start(ctx); err != nil {
		return fmt.Errorf("restart after rollback: %w", err)
	}
	if err := d.waitHealthy(ctx); err != nil {
		return fmt.Errorf("health check after rollback: %w", err)
	}
	return nil
}

type apiClient struct {
	base   string
	token  string
	server string
	http   *http.Client
}

type apiError struct {
	StatusCode int
	Body       string
}

func (e *apiError) Error() string {
	return fmt.Sprintf("Pelican API returned %d: %s", e.StatusCode, e.Body)
}

func isNotFound(err error) bool {
	var ae *apiError
	return errors.As(err, &ae) && ae.StatusCode == http.StatusNotFound
}

func newAPIClient(cfg config) *apiClient {
	return &apiClient{
		base:   cfg.panelURL,
		token:  cfg.token,
		server: cfg.server,
		http: &http.Client{
			Timeout: 5 * time.Minute,
			CheckRedirect: func(_ *http.Request, _ []*http.Request) error {
				return http.ErrUseLastResponse
			},
		},
	}
}

func (c *apiClient) endpoint(rest string) string {
	return c.base + "/api/client/servers/" + url.PathEscape(c.server) + "/" + rest
}

func (c *apiClient) request(ctx context.Context, method, rest string, body []byte, contentType string) ([]byte, error) {
	req, err := http.NewRequestWithContext(ctx, method, c.endpoint(rest), bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Authorization", "Bearer "+c.token)
	req.Header.Set("Accept", "application/vnd.pterodactyl.v1+json, application/json")
	req.Header.Set("User-Agent", "cubit-pelican-deploy")
	if contentType != "" {
		req.Header.Set("Content-Type", contentType)
	}
	resp, err := c.http.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	out, _ := io.ReadAll(io.LimitReader(resp.Body, 8<<10))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		msg := strings.TrimSpace(string(out))
		if msg == "" {
			msg = http.StatusText(resp.StatusCode)
		}
		return nil, &apiError{StatusCode: resp.StatusCode, Body: msg}
	}
	return out, nil
}

func (c *apiClient) writeFile(ctx context.Context, name string, data []byte) error {
	q := url.Values{"file": {"/" + name}}.Encode()
	_, err := c.request(ctx, http.MethodPost, "files/write?"+q, data, "application/octet-stream")
	return err
}

func (c *apiClient) chmodFile(ctx context.Context, name, mode string) error {
	body, _ := json.Marshal(map[string]any{
		"root":  "/",
		"files": []map[string]string{{"file": name, "mode": mode}},
	})
	_, err := c.request(ctx, http.MethodPost, "files/chmod", body, "application/json")
	return err
}

func (c *apiClient) renameFile(ctx context.Context, from, to string) error {
	body, _ := json.Marshal(map[string]any{
		"root":  "/",
		"files": []map[string]string{{"from": from, "to": to}},
	})
	_, err := c.request(ctx, http.MethodPut, "files/rename", body, "application/json")
	return err
}

func (c *apiClient) deleteFile(ctx context.Context, name string) error {
	body, _ := json.Marshal(map[string]any{
		"root":  "/",
		"files": []string{name},
	})
	_, err := c.request(ctx, http.MethodPost, "files/delete", body, "application/json")
	return err
}

func (c *apiClient) power(ctx context.Context, signal string) error {
	body, _ := json.Marshal(map[string]string{"signal": signal})
	_, err := c.request(ctx, http.MethodPost, "power", body, "application/json")
	return err
}

type resources struct {
	Attributes struct {
		CurrentState string `json:"current_state"`
	} `json:"attributes"`
}

func (c *apiClient) state(ctx context.Context) (string, error) {
	body, err := c.request(ctx, http.MethodGet, "resources", nil, "")
	if err != nil {
		return "", err
	}
	var r resources
	if err := json.Unmarshal(body, &r); err != nil {
		return "", fmt.Errorf("decode resources: %w", err)
	}
	if r.Attributes.CurrentState == "" {
		return "", errors.New("resources response has no current_state")
	}
	return r.Attributes.CurrentState, nil
}

func (c *apiClient) waitForState(ctx context.Context, timeout time.Duration, wanted ...string) error {
	deadline := time.Now().Add(timeout)
	var last string
	for time.Now().Before(deadline) {
		state, err := c.state(ctx)
		if err != nil {
			return err
		}
		last = state
		for _, w := range wanted {
			if state == w {
				return nil
			}
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(1 * time.Second):
		}
	}
	return fmt.Errorf("server stayed %q; wanted %s", last, strings.Join(wanted, " or "))
}

func main() {
	dryRun := flag.Bool("dry-run", false, "validate configuration and the local binary without calling Pelican")
	flag.Parse()
	cfg, err := loadConfig(*dryRun)
	if err != nil {
		log.Fatal(err)
	}
	if *dryRun {
		info, err := os.Stat(cfg.binaryPath)
		if err != nil {
			log.Fatal(err)
		}
		log.Printf("dry run ok: would deploy %s (%d bytes) to %s server %s as /%s",
			cfg.binaryPath, info.Size(), cfg.panelURL, cfg.server, cfg.remotePath)
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Minute)
	defer cancel()
	if err := newDeployer(cfg).run(ctx); err != nil {
		log.Fatal(err)
	}
}
