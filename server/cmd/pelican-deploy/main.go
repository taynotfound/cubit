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
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/url"
	"os"
	"path"
	"sort"
	"strconv"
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
	backupMode string
	backupKeep int
	adminURL   string
	adminSHA   string
	statsURL   string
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
		backupMode: strings.ToLower(strings.TrimSpace(os.Getenv("CUBIT_BACKUP"))),
		backupKeep: envInt("CUBIT_BACKUP_KEEP", 7),
		adminURL:   strings.TrimSpace(os.Getenv("CUBIT_ADMIN_URL")),
		adminSHA:   strings.ToLower(strings.TrimSpace(os.Getenv("CUBIT_ADMIN_SHA256"))),
		statsURL:   strings.TrimSpace(os.Getenv("CUBIT_STATS_URL")),
	}
	c.panelURL = strings.TrimRight(c.panelURL, "/")
	if c.panelURL == "" {
		return c, errors.New("PELICAN_URL is empty")
	}
	u, err := url.Parse(c.panelURL)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return c, fmt.Errorf("PELICAN_URL must be an http(s) URL, got %q", c.panelURL)
	}
	if u.Scheme == "http" && !isLoopback(u.Hostname()) {
		return c, fmt.Errorf("PELICAN_URL must be https, got %q: the token would cross the network in the clear", c.panelURL)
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
	if c.adminURL == "" {
		if base, ok := strings.CutSuffix(c.healthURL, "/healthz"); ok {
			c.adminURL = base + "/admin"
		}
	}
	if c.statsURL == "" {
		if base, ok := strings.CutSuffix(c.healthURL, "/healthz"); ok {
			c.statsURL = base + "/v1/stats"
		}
	}
	if c.adminSHA != "" && (len(c.adminSHA) != 64 || !isHex(c.adminSHA)) {
		return c, errors.New("CUBIT_ADMIN_SHA256 must be the 64-character hex SHA-256 of admin.html")
	}
	switch c.backupMode {
	case "", "off", "auto", "required":
	default:
		return c, fmt.Errorf("CUBIT_BACKUP must be off, auto or required, got %q", c.backupMode)
	}
	u, err = url.Parse(c.healthURL)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return c, fmt.Errorf("CUBIT_HEALTH_URL must be an http(s) URL, got %q", c.healthURL)
	}
	return c, nil
}

func isLoopback(host string) bool {
	ip := net.ParseIP(host)
	return host == "localhost" || ip != nil && ip.IsLoopback()
}

func isHex(s string) bool {
	for _, r := range s {
		if (r < '0' || r > '9') && (r < 'a' || r > 'f') {
			return false
		}
	}
	return true
}

func envInt(key string, fallback int) int {
	v, err := strconv.Atoi(strings.TrimSpace(os.Getenv(key)))
	if err != nil || v < 0 {
		return fallback
	}
	return v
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
	if d.cfg.backupMode != "" && d.cfg.backupMode != "off" {
		if err := d.backup(ctx); err != nil {
			if d.cfg.backupMode == "required" {
				return fmt.Errorf("pre-deploy backup: %w", err)
			}
			log.Printf("warning: pre-deploy backup failed; continuing without a fresh snapshot: %v", err)
		}
	}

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
	if err := d.smoke(ctx); err != nil {
		d.restore(ctx, hasBackup, backup)
		return fmt.Errorf("post-deploy smoke check: %w", err)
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

// backup asks Pelican to snapshot the whole server before the binary swap. The
// panel's backup storage is the off-host copy when it is configured for S3;
// otherwise it is still a separate, restorable archive from the daily local
// cubit-db backups. In required mode a failure aborts before anything changes;
// auto mode logs the failure and continues for an explicit emergency deploy.
func (d *deployer) backup(ctx context.Context) error {
	name := "cubit-deploy-" + time.Now().UTC().Format("20060102-150405")
	uuid, err := d.api.createBackup(ctx, name)
	if backupQuotaFull(err) {
		// Panels cap backups per server, and that cap can be lower than the
		// retention setting. Without making room, a full panel would deadlock
		// every deploy. Free one snapshot this deployer made, never a user or
		// locked backup, then retry the create once.
		log.Printf("pre-deploy backup: Pelican is at its backup limit; removing the oldest finished deploy snapshot to make room")
		if freeErr := d.api.freeBackupSlot(ctx); freeErr != nil {
			return fmt.Errorf("create server backup: %w (could not free a backup slot: %v)", err, freeErr)
		}
		uuid, err = d.api.createBackup(ctx, name)
	}
	if err != nil {
		return fmt.Errorf("create server backup: %w", err)
	}
	log.Printf("created pre-deploy backup %s (%s); waiting for it to complete", name, uuid)
	if err := d.api.waitBackup(ctx, uuid, 5*time.Minute); err != nil {
		return fmt.Errorf("wait for server backup %s: %w", uuid, err)
	}
	log.Printf("pre-deploy backup %s is complete", uuid)
	if d.cfg.backupKeep > 0 {
		if err := d.api.pruneBackups(ctx, name, d.cfg.backupKeep); err != nil {
			log.Printf("warning: could not prune old Pelican deploy backups: %v", err)
		}
	}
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

// smoke checks the surfaces users actually depend on after the health endpoint
// says the new process is up. A new binary that serves a stale admin page or a
// broken stats API is not a successful deploy.
func (d *deployer) smoke(ctx context.Context) error {
	if d.cfg.adminURL != "" {
		body, err := d.get(ctx, d.cfg.adminURL, 2<<20)
		if err != nil {
			return fmt.Errorf("GET admin page: %w", err)
		}
		if d.cfg.adminSHA != "" {
			sum := sha256.Sum256(body)
			got := hex.EncodeToString(sum[:])
			if got != d.cfg.adminSHA {
				return fmt.Errorf("admin page hash is %s; want %s", got, d.cfg.adminSHA)
			}
		}
	}
	if d.cfg.statsURL != "" {
		body, err := d.get(ctx, d.cfg.statsURL, 64<<10)
		if err != nil {
			return fmt.Errorf("GET /v1/stats: %w", err)
		}
		var stats struct {
			Players *int `json:"players"`
		}
		if err := json.Unmarshal(body, &stats); err != nil || stats.Players == nil {
			return errors.New("/v1/stats did not return a players count")
		}
	}
	return nil
}

func (d *deployer) get(ctx context.Context, target string, limit int64) ([]byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "cubit-pelican-deploy")
	req.Header.Set("Cache-Control", "no-cache")
	resp, err := d.health.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, limit+1))
	if err != nil {
		return nil, err
	}
	if int64(len(body)) > limit {
		return nil, fmt.Errorf("response larger than %d bytes", limit)
	}
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("returned %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
	}
	return body, nil
}

// restore puts the previous binary back and restarts it. It is best effort:
// the caller reports the original deployment failure. A failed health check is
// the only reason to roll back.
func (d *deployer) restore(ctx context.Context, hasBackup bool, backup string) {
	// Give Pelican a short chance to settle, but never let a stale state label
	// turn rollback into another long wait. A failed stop is logged but must not
	// skip the start below: a rollback that leaves the process stopped is worse
	// than the deploy failure it was handling.
	if err := d.api.power(ctx, "stop"); err != nil {
		log.Printf("rollback warning: stop: %v", err)
	} else if err := d.api.waitForState(ctx, 30*time.Second, "offline", "stopped"); err != nil {
		log.Printf("rollback warning: wait for stop: %v", err)
	}
	restoreErr := error(nil)
	if hasBackup {
		if err := d.api.deleteFile(ctx, d.cfg.remotePath); err != nil && !isNotFound(err) {
			restoreErr = fmt.Errorf("remove new binary: %w", err)
		} else if err := d.api.renameFile(ctx, backup, d.cfg.remotePath); err != nil {
			restoreErr = fmt.Errorf("restore previous binary: %w", err)
		} else if err := d.api.chmodFile(ctx, d.cfg.remotePath, "755"); err != nil {
			restoreErr = fmt.Errorf("restore executable mode: %w", err)
		}
	}
	if err := d.api.power(ctx, "start"); err != nil {
		log.Printf("rollback failed: restart: %v (previous restore error: %v)", err, restoreErr)
		return
	}
	// Do not require current_state == running here either: health is the
	// signal that matters.
	if err := d.waitHealthy(ctx, ""); err != nil {
		log.Printf("rollback failed: health check: %v (previous restore error: %v)", err, restoreErr)
		return
	}
	if restoreErr != nil {
		log.Printf("rollback incomplete: %v; server is responding but may still be the new binary", restoreErr)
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

// backupQuotaFull reports whether Pelican refused a backup because the server
// already holds its maximum number of backups.
func backupQuotaFull(err error) bool {
	var ae *apiError
	if !errors.As(err, &ae) || ae.StatusCode != http.StatusBadRequest {
		return false
	}
	return strings.Contains(ae.Body, "TooManyBackupsException") ||
		strings.Contains(strings.ToLower(ae.Body), "reached its limit")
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
	out, _ := io.ReadAll(io.LimitReader(resp.Body, 64<<10))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		msg := strings.TrimSpace(string(out))
		if msg == "" {
			msg = http.StatusText(resp.StatusCode)
		}
		if len(msg) > 512 {
			msg = msg[:512] + "…"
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

type backupAttributes struct {
	UUID         string  `json:"uuid"`
	Name         string  `json:"name"`
	CreatedAt    string  `json:"created_at"`
	IsSuccessful bool    `json:"is_successful"`
	IsLocked     bool    `json:"is_locked"`
	CompletedAt  *string `json:"completed_at"`
}

type backupEnvelope struct {
	Attributes backupAttributes `json:"attributes"`
}

func (c *apiClient) createBackup(ctx context.Context, name string) (string, error) {
	body, _ := json.Marshal(map[string]any{"name": name, "ignored": "", "is_locked": false})
	out, err := c.request(ctx, http.MethodPost, "backups", body, "application/json")
	if err != nil {
		return "", err
	}
	var b backupEnvelope
	if err := json.Unmarshal(out, &b); err != nil {
		return "", fmt.Errorf("decode backup response: %w", err)
	}
	if b.Attributes.UUID == "" {
		return "", errors.New("backup response has no uuid")
	}
	return b.Attributes.UUID, nil
}

func (c *apiClient) backupStatus(ctx context.Context, uuid string) (backupAttributes, error) {
	body, err := c.request(ctx, http.MethodGet, "backups/"+url.PathEscape(uuid), nil, "")
	if err != nil {
		return backupAttributes{}, err
	}
	var b backupEnvelope
	if err := json.Unmarshal(body, &b); err != nil {
		return backupAttributes{}, fmt.Errorf("decode backup status: %w", err)
	}
	return b.Attributes, nil
}

func (c *apiClient) waitBackup(ctx context.Context, uuid string, timeout time.Duration) error {
	deadline := time.Now().Add(timeout)
	var last string
	for time.Now().Before(deadline) {
		b, err := c.backupStatus(ctx, uuid)
		if err != nil {
			return err
		}
		last = fmt.Sprintf("successful=%v completed_at=%v", b.IsSuccessful, b.CompletedAt)
		if b.IsSuccessful {
			return nil
		}
		if b.CompletedAt != nil {
			return fmt.Errorf("Pelican marked backup %s failed (%s)", uuid, last)
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(2 * time.Second):
		}
	}
	return fmt.Errorf("backup %s did not complete after %s (%s)", uuid, timeout, last)
}

type backupList struct {
	Data []backupEnvelope `json:"data"`
}

// deployBackups lists the unlocked snapshots this deployer created, newest
// first. The panel's list order is not trusted.
func (c *apiClient) deployBackups(ctx context.Context) ([]backupAttributes, error) {
	body, err := c.request(ctx, http.MethodGet, "backups?per_page=50", nil, "")
	if err != nil {
		return nil, err
	}
	var list backupList
	if err := json.Unmarshal(body, &list); err != nil {
		return nil, fmt.Errorf("decode backups: %w", err)
	}
	var out []backupAttributes
	for _, entry := range list.Data {
		b := entry.Attributes
		if b.UUID == "" || b.IsLocked || !strings.HasPrefix(b.Name, "cubit-deploy-") {
			continue
		}
		out = append(out, b)
	}
	sort.SliceStable(out, func(i, j int) bool {
		a, b := out[i], out[j]
		ta, ea := time.Parse(time.RFC3339, a.CreatedAt)
		tb, eb := time.Parse(time.RFC3339, b.CreatedAt)
		if ea == nil && eb == nil && !ta.Equal(tb) {
			return ta.After(tb)
		}
		return a.CreatedAt > b.CreatedAt
	})
	return out, nil
}

// pruneBackups removes only old snapshots created by this deployer. It never
// removes the just-created snapshot or a locked one, and retains keep total
// snapshots.
func (c *apiClient) pruneBackups(ctx context.Context, current string, keep int) error {
	if keep <= 1 {
		return nil
	}
	candidates, err := c.deployBackups(ctx)
	if err != nil {
		return err
	}
	kept := 0
	for _, b := range candidates {
		if b.UUID == current {
			continue
		}
		if kept < keep-1 {
			kept++
			continue
		}
		if err := c.deleteBackup(ctx, b.UUID); err != nil {
			return fmt.Errorf("delete old backup %s: %w", b.UUID, err)
		}
	}
	return nil
}

// freeBackupSlot deletes the oldest finished, unlocked snapshot this deployer
// created, to make room when the panel's backup quota is already full. A
// user-created or locked backup is never a candidate.
func (c *apiClient) freeBackupSlot(ctx context.Context) error {
	backups, err := c.deployBackups(ctx)
	if err != nil {
		return err
	}
	for i := len(backups) - 1; i >= 0; i-- {
		b := backups[i]
		if !b.IsSuccessful {
			continue
		}
		if err := c.deleteBackup(ctx, b.UUID); err != nil {
			return fmt.Errorf("delete old backup %s: %w", b.UUID, err)
		}
		log.Printf("deleted old deploy backup %s (%s) to free a backup slot", b.UUID, b.Name)
		return nil
	}
	return errors.New("there is no finished, unlocked cubit-deploy-* snapshot to remove")
}

func (c *apiClient) deleteBackup(ctx context.Context, uuid string) error {
	_, err := c.request(ctx, http.MethodDelete, "backups/"+url.PathEscape(uuid), nil, "")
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
