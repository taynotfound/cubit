// Command pelican-deploy uploads a built Cubit leaderboard binary to the Pelican
// server, swaps it in, restarts the server, and waits for the public health
// endpoint to report the new build.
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
	build      string
}

func loadConfig(allowNoToken bool) (config, error) {
	c := config{
		panelURL:   envOr("PELICAN_URL", defaultPanel),
		token:      strings.TrimSpace(os.Getenv("PELICAN_TOKEN")),
		server:     envOr("PELICAN_SERVER", defaultServer),
		binaryPath: envOr("PELICAN_BINARY_PATH", defaultBinary),
		remotePath: envOr("PELICAN_REMOTE_PATH", defaultBinary),
		healthURL:  envOr("CUBIT_HEALTH_URL", defaultHealth),
		build:      strings.TrimSpace(os.Getenv("CUBIT_BUILD")),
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
	u, err = url.Parse(c.healthURL)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return c, fmt.Errorf("CUBIT_HEALTH_URL must be an http(s) URL, got %q", c.healthURL)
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
	cfg        config
	api        *apiClient
	health     *http.Client
	healthWait time.Duration
}

func newDeployer(cfg config) *deployer {
	return &deployer{
		cfg:        cfg,
		api:        newAPIClient(cfg),
		health:     &http.Client{Timeout: 8 * time.Second},
		healthWait: 120 * time.Second,
	}
}

// run never stops the old process until the replacement has been uploaded and
// made executable. The old binary is renamed aside only after that, and the
// process is restarted once. That keeps upload time out of the downtime window.
func (d *deployer) run(ctx context.Context) error {
	data, err := os.ReadFile(d.cfg.binaryPath)
	if err != nil {
		return fmt.Errorf("read local binary: %w", err)
	}
	if len(data) == 0 {
		return errors.New("local binary is empty")
	}
	staging := d.cfg.remotePath + ".new"
	backup := d.cfg.remotePath + ".previous"
	log.Printf("deploying %s (%d bytes) to %s server %s as /%s",
		d.cfg.binaryPath, len(data), d.cfg.panelURL, d.cfg.server, d.cfg.remotePath)

	// Remove leftovers from an interrupted deploy. None of this touches the
	// running server's binary.
	if err := d.api.deleteFile(ctx, staging); err != nil && !isNotFound(err) {
		return fmt.Errorf("remove stale staging file: %w", err)
	}
	if err := d.api.deleteFile(ctx, backup); err != nil && !isNotFound(err) {
		return fmt.Errorf("remove old backup: %w", err)
	}
	defer func() {
		// If the swap never happened, leave no half-written staging binary.
		if err := d.api.deleteFile(context.Background(), staging); err != nil && !isNotFound(err) {
			log.Printf("warning: could not remove staging file %s: %v", staging, err)
		}
	}()

	// Upload and chmod while the old process is still serving traffic.
	if err := d.api.writeFile(ctx, staging, data); err != nil {
		return fmt.Errorf("upload binary: %w", err)
	}
	if err := d.api.chmodFile(ctx, staging, "755"); err != nil {
		return fmt.Errorf("make binary executable: %w", err)
	}

	// Atomic swap: a running Linux process keeps the old inode, so the old
	// server stays up until the restart signal below.
	hasBackup := false
	if err := d.api.renameFile(ctx, d.cfg.remotePath, backup); err == nil {
		hasBackup = true
	} else if !isNotFound(err) {
		return fmt.Errorf("back up current binary: %w", err)
	}
	if err := d.api.renameFile(ctx, staging, d.cfg.remotePath); err != nil {
		if hasBackup {
			_ = d.api.renameFile(ctx, backup, d.cfg.remotePath)
		}
		return fmt.Errorf("swap in new binary: %w", err)
	}

	if err := d.api.power(ctx, "restart"); err != nil {
		d.restore(ctx, hasBackup, backup)
		return fmt.Errorf("restart server: %w", err)
	}
	if err := d.waitHealthy(ctx, d.cfg.build); err != nil {
		d.restore(ctx, hasBackup, backup)
		return fmt.Errorf("health check after deploy: %w", err)
	}

	if hasBackup {
		if err := d.api.deleteFile(ctx, backup); err != nil {
			// The deploy is healthy; a stale backup is harmless and will be
			// replaced on the next run.
			log.Printf("warning: could not remove backup %s: %v", backup, err)
		}
	}
	log.Printf("deployed successfully; %s is healthy%s", d.cfg.healthURL, buildSuffix(d.cfg.build))
	return nil
}

func buildSuffix(build string) string {
	if build == "" {
		return ""
	}
	return " (build " + build + ")"
}

// waitHealthy treats the application health endpoint as authoritative. Pelican
// can leave current_state at "starting" even after the process is serving; the
// old deployer treated that as a failure and rolled back a healthy deploy.
func (d *deployer) waitHealthy(ctx context.Context, wantBuild string) error {
	wait := d.healthWait
	if wait <= 0 {
		wait = 120 * time.Second
	}
	deadline := time.Now().Add(wait)
	var last string
	for time.Now().Before(deadline) {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, d.cfg.healthURL, nil)
		if err != nil {
			return err
		}
		req.Header.Set("User-Agent", "cubit-pelican-deploy")
		req.Header.Set("Cache-Control", "no-cache")
		resp, err := d.health.Do(req)
		if err == nil {
			body, _ := io.ReadAll(io.LimitReader(resp.Body, 4<<10))
			resp.Body.Close()
			if resp.StatusCode == http.StatusOK {
				var h struct {
					OK    bool   `json:"ok"`
					Build string `json:"build"`
				}
				if json.Unmarshal(body, &h) == nil && h.OK {
					if wantBuild == "" || h.Build == wantBuild {
						return nil
					}
					last = fmt.Sprintf("healthy but build is %q; want %q", h.Build, wantBuild)
				} else {
					last = fmt.Sprintf("health returned %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
				}
			} else {
				last = fmt.Sprintf("health returned %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
			}
		} else {
			last = err.Error()
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(2 * time.Second):
		}
	}
	return fmt.Errorf("not healthy after %s: %s", wait, last)
}

// restore puts the previous binary back and restarts it. It is best effort:
// the caller reports the original deployment failure. A failed health check is
// the only reason to roll back.
func (d *deployer) restore(ctx context.Context, hasBackup bool, backup string) {
	// Give Pelican a short chance to settle, but never let a stale state label
	// turn rollback into another long wait.
	_ = d.api.power(ctx, "stop")
	_ = d.api.waitForState(ctx, 30*time.Second, "offline", "stopped")
	if hasBackup {
		_ = d.api.deleteFile(ctx, d.cfg.remotePath)
		if err := d.api.renameFile(ctx, backup, d.cfg.remotePath); err != nil {
			log.Printf("rollback failed: restore previous binary: %v", err)
			return
		}
		if err := d.api.chmodFile(ctx, d.cfg.remotePath, "755"); err != nil {
			log.Printf("rollback failed: restore executable mode: %v", err)
			return
		}
	}
	if err := d.api.power(ctx, "start"); err != nil {
		log.Printf("rollback failed: restart: %v", err)
		return
	}
	// Do not require current_state == running here either: health is the
	// signal that matters.
	if err := d.waitHealthy(ctx, ""); err != nil {
		log.Printf("rollback failed: health check: %v", err)
		return
	}
	log.Printf("rolled back to the previous binary; server is healthy")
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
		case <-time.After(time.Second):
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
		log.Printf("dry run ok: would deploy %s (%d bytes) to %s server %s as /%s%s",
			cfg.binaryPath, info.Size(), cfg.panelURL, cfg.server, cfg.remotePath, buildSuffix(cfg.build))
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Minute)
	defer cancel()
	if err := newDeployer(cfg).run(ctx); err != nil {
		log.Fatal(err)
	}
}
