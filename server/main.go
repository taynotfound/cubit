// Cubit leaderboard: stdlib-only API that verifies every ranked run by regenerating the puzzle and replaying
// the player's taps, so scores are computed here and can't simply be posted.
package main

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"slices"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
	"unicode"
)

const publicURL = "https://cubit-lb-api.taymaerz.de"

// buildID is set by the release build (go build -ldflags "-X main.buildID=<commit>").
// /healthz exposes it so a deploy can prove the new binary, not the old process,
// is answering. Empty in local builds and tests.
var buildID = ""

type Run struct {
	ID, Device, Label, Diff string
	Spec                    LevelSpec
	Free, All               bool // All: full-clear goal
	Day                     int  // daily cube runs only
	Week                    int  // weekly challenge runs only
	Started                 time.Time
	Endless                 string // endless run id, for mode "endless"
	K                       int    // which cube of the endless run (from 0)
	Guess                   bool   // endless: the app didn't say which cube, so K is the one the server expects
	AskLives, AskSec        int    // endless, with Guess: what the app asked for, should it be on a later cube
	Lives                   int    // endless: lives carried in from the last cube (0: the mode's own)
	BonusSec                int    // endless: seconds bought between cubes
	// For the anonymous totals (analytics.go): where the run was played, the app build, and the campaign level.
	Mode, App string
	Level     int
}

type App struct {
	store       *Store
	limits      *Limiter
	adminToken  string
	statsToken  string // reads the Analytics page's totals and nothing else (analytics.go)
	allowDirect bool   // accept requests that bypass the HTTPS proxy (tests / local dev only)
	serverIP    string // our own public IP: the proxy on this host connects from it
	proxyIP     net.IP // the proxy's address, if pinned (CUBIT_PROXY_IP): then nothing else is taken for it
	now         func() time.Time

	mu   sync.Mutex
	runs map[string]*Run

	world     *worldBoard // the World Cube's live board; guarded by store.mu
	worldNext chan int64  // deep seeds for the next World Cubes, found off the lock (nil in tests: random seeds)
}

// ---------- helpers ----------

func randID(n int) string {
	b := make([]byte, n)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return hex.EncodeToString(b)
}

func hashSecret(s string) string { h := sha256.Sum256([]byte(s)); return hex.EncodeToString(h[:]) }

func send(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(v)
}

func fail(w http.ResponseWriter, code int, msg string) {
	send(w, code, map[string]string{"error": msg})
}

// decode reads exactly one JSON object with no unknown fields, capped in size.
func decode(w http.ResponseWriter, r *http.Request, limit int64, v any) bool {
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, limit))
	dec.DisallowUnknownFields()
	if err := dec.Decode(v); err != nil {
		fail(w, http.StatusBadRequest, "bad request body")
		return false
	}
	if _, err := dec.Token(); !errors.Is(err, io.EOF) {
		fail(w, http.StatusBadRequest, "one JSON object only")
		return false
	}
	return true
}

func cleanName(s string) (string, bool) {
	var b strings.Builder
	space := false
	for _, r := range strings.TrimSpace(s) {
		switch {
		case unicode.IsLetter(r) || unicode.IsDigit(r) || r == '_' || r == '.' || r == '-':
			b.WriteRune(r)
			space = false
		case r == ' ' && !space:
			b.WriteRune(r)
			space = true
		}
	}
	out := []rune(strings.TrimSpace(b.String()))
	if len(out) > 16 {
		out = []rune(strings.TrimSpace(string(out[:16])))
	}
	return string(out), len(out) >= 2 && !offensive(string(out))
}

func isPrivate(ip net.IP) bool { return ip != nil && (ip.IsLoopback() || ip.IsPrivate()) }

// isProxy says whether a connection from this address is the HTTPS proxy's: the pinned one if there is one, else
// anything on this host or its private network.
func (a *App) isProxy(host string) bool {
	ip := net.ParseIP(host)
	if a.proxyIP != nil {
		return a.proxyIP.Equal(ip)
	}
	return isPrivate(ip) || host == a.serverIP
}

// ipKey is the address as a rate limit counts it. One IPv6 customer has at least a whole /64 to pick addresses from, so
// those count as one.
func ipKey(ip string) string {
	p := net.ParseIP(ip)
	if p == nil || p.To4() != nil {
		return ip
	}
	return p.Mask(net.CIDRMask(64, 128)).String() + "/64"
}

// clientIP trusts forwarding headers only from the proxy on this host; viaProxy reports whether it came through it.
func (a *App) clientIP(r *http.Request) (ip string, viaProxy bool) {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	if !a.isProxy(host) {
		return host, false
	}
	if v := net.ParseIP(strings.TrimSpace(r.Header.Get("X-Real-IP"))); v != nil {
		return v.String(), true
	}
	// The proxy adds the address it saw at the end; whatever stands before that came from the client.
	hops := strings.Split(strings.Join(r.Header.Values("X-Forwarded-For"), ","), ",")
	if v := net.ParseIP(strings.TrimSpace(hops[len(hops)-1])); v != nil {
		return v.String(), true
	}
	return host, false
}

// auth resolves "Authorization: Bearer <device>.<secret>".
func (a *App) auth(r *http.Request) (string, *Device, int) {
	tok, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	id, secret, ok2 := strings.Cut(tok, ".")
	if !ok || !ok2 || len(id) != 32 || secret == "" {
		return "", nil, http.StatusUnauthorized
	}
	a.store.mu.Lock()
	defer a.store.mu.Unlock()
	d := a.store.db.Devices[id]
	if d == nil || subtle.ConstantTimeCompare([]byte(d.TokenHash), []byte(hashSecret(secret))) != 1 {
		return "", nil, http.StatusUnauthorized
	}
	if d.Banned {
		return "", nil, http.StatusForbidden
	}
	if day := int(a.now().Unix() / 86400); d.Seen != day {
		d.Seen = day
		a.store.markDirty()
	}
	return id, d, 0
}

// ---------- middleware ----------

func (a *App) wrap(h http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hd := w.Header()
		hd.Set("X-Content-Type-Options", "nosniff")
		hd.Set("Referrer-Policy", "no-referrer")
		hd.Set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
		hd.Set("Strict-Transport-Security", "max-age=31536000")
		hd.Set("Cache-Control", "no-store")
		if r.Method == http.MethodGet && !strings.HasPrefix(r.URL.Path, "/v1/admin") {
			hd.Set("Access-Control-Allow-Origin", "*") // public read-only data, for the website (player count, profiles)
		}
		defer func() {
			if p := recover(); p != nil {
				log.Printf("panic on %s %s: %v", r.Method, r.URL.Path, p)
				fail(w, http.StatusInternalServerError, "internal error")
			}
		}()
		ip, via := a.clientIP(r)
		if !via && !a.allowDirect && r.URL.Path != "/healthz" {
			fail(w, http.StatusForbidden, "use "+publicURL)
			return
		}
		if !a.limits.allow("all:"+ipKey(ip), 120, 240) {
			fail(w, http.StatusTooManyRequests, "slow down")
			return
		}
		h.ServeHTTP(w, r)
	})
}

// ---------- handlers ----------

func (a *App) register(w http.ResponseWriter, r *http.Request) {
	ip, _ := a.clientIP(r)
	if !a.limits.allow("reg:"+ipKey(ip), 3, 0.05) || !a.limits.allow("reg:*", 30, 30) {
		fail(w, http.StatusTooManyRequests, "too many new players from here, try later")
		return
	}
	var b struct{ Name string }
	if !decode(w, r, 1024, &b) {
		return
	}
	// The app allows any 1-16 character name; one that doesn't clean (one letter, emoji only, a slur) must not lock
	// the player out of rankings forever, so it registers as "Player" and can be renamed on a later run.
	name, ok := cleanName(b.Name)
	if !ok {
		name = "Player"
	}
	id, secret := randID(16), base64.RawURLEncoding.EncodeToString([]byte(randID(32)))
	a.store.mu.Lock()
	a.store.db.Devices[id] = &Device{Name: name, TokenHash: hashSecret(secret), Created: a.now().Unix(), Seen: int(a.now().Unix() / 86400), Code: a.store.newCode()}
	a.store.mu.Unlock()
	a.store.markDirty()
	log.Printf("register %s %q from %s", id[:8], name, ip)
	send(w, http.StatusOK, map[string]string{"token": id + "." + secret, "name": name})
}

func (a *App) startRun(w http.ResponseWriter, r *http.Request) {
	dev, d, code := a.auth(r)
	if code != 0 {
		fail(w, code, "not signed in")
		return
	}
	if !a.limits.allow("start:"+dev, 20, 20) {
		fail(w, http.StatusTooManyRequests, "slow down")
		return
	}
	var b struct {
		Mode, Difficulty, Name string
		Goal                   string // "" or "pink": free the pink arrow; "all": clear the cube, pink last
		Level, N, MaxLen, Day  int
		Week                   int
		Seed                   int64 // free cubes; daily cubes from app 1.10.1 (see legacyDailySpec)
		Special                bool  // app 1.7+: special arrows on campaign, free and endless cubes; older apps never send it
		NoLocks                bool  // app 1.7.4+: those cubes come without locked arrows
		Endless                string
		K                      *int // app 1.12.1+: which cube of the endless run this is (from 0)
		Lives, BonusSec        int
		App                    int // app 1.12+: its build number, only ever counted in the anonymous totals (analytics.go)
	}
	if !decode(w, r, 1024, &b) {
		return
	}
	if _, ok := difficulties[b.Difficulty]; !ok {
		fail(w, http.StatusBadRequest, "unknown difficulty")
		return
	}
	run := &Run{ID: randID(16), Device: dev, Diff: b.Difficulty, Started: a.now(), Mode: b.Mode, App: appKey(b.App), Level: b.Level}
	switch b.Mode {
	case "campaign":
		if b.Level < 1 || b.Level > 100_000 {
			fail(w, http.StatusBadRequest, "bad level")
			return
		}
		run.Spec, run.Label = specForLevel(b.Level), fmt.Sprintf("Level %d", b.Level)
	case "daily":
		// The phone's UTC day may differ from ours around midnight; allow one day either way.
		if today := int(a.now().Unix() / 86400); b.Day < today-1 || b.Day > today+1 {
			fail(w, http.StatusBadRequest, "that daily cube is closed")
			return
		}
		spec := dailySpec(b.Day)
		if b.Seed != spec.Seed { // app 1.10.1+ sends the daily's seed; older apps send none and build the legacy cube
			spec = legacyDailySpec(b.Day)
		}
		run.Spec, run.Label, run.Day = spec, "Daily "+time.Unix(int64(b.Day)*86400, 0).UTC().Format("2 Jan"), b.Day
	case "weekly":
		// Around the week boundary the phone and server may disagree by a week; allow one either way.
		if now := utcWeek(int(a.now().Unix() / 86400)); b.Week < now-1 || b.Week > now+1 {
			fail(w, http.StatusBadRequest, "that weekly challenge is closed")
			return
		}
		run.Spec, run.Week = weekSpec(b.Week), b.Week
		run.Label = "Week of " + time.Unix(int64(b.Week*7-3)*86400, 0).UTC().Format("2 Jan")
	case "speedrun":
		if today := int(a.now().Unix() / 86400); b.Day < today-1 || b.Day > today+1 {
			fail(w, http.StatusBadRequest, "that day's speedrun is closed")
			return
		}
		if b.Difficulty != "Zen" || b.Goal == "all" {
			fail(w, http.StatusBadRequest, "a speedrun has its own rules")
			return
		}
		run.Day, run.Label = b.Day, "Speedrun "+time.Unix(int64(b.Day)*86400, 0).UTC().Format("2 Jan")
	case "free":
		if b.N < 2 || b.N > 18 || b.MaxLen < 2 || b.MaxLen > 24 { // 18 = replayed campaign levels
			fail(w, http.StatusBadRequest, "bad cube size")
			return
		}
		run.Spec, run.Free, run.Label = LevelSpec{N: b.N, MaxLen: b.MaxLen, Seed: b.Seed}, true, fmt.Sprintf("Free %d×%d", b.N, b.N)
	case "endless":
		a.store.mu.Lock()
		e := a.store.db.Endless[b.Endless]
		var spec LevelSpec
		k, day, mine := 0, 0, e != nil && e.Device == dev
		if mine {
			k, day = e.next(), e.Day
			if b.K != nil {
				// The phone says which cube it is on. It may be past the one we expect (a result never got here),
				// never before it: a cube counts once.
				if *b.K < k || *b.K > 1_000_000 {
					a.store.mu.Unlock()
					fail(w, http.StatusConflict, "that cube is already counted")
					return
				}
				k = *b.K
			}
			spec = endlessSpec(e.Seed, k)
		}
		a.store.mu.Unlock()
		if !mine {
			fail(w, http.StatusNotFound, "endless run not found")
			return
		}
		// Lives carry over. A cleared cube can add two (the +1 life pick after it, and a life powerup used on it)
		// and 15 seconds: never more than that.
		run.Spec, run.Free, run.Endless, run.K, run.Guess = spec, true, b.Endless, k, b.K == nil
		run.AskLives, run.AskSec = max(0, b.Lives), max(0, b.BonusSec)
		run.Lives, run.BonusSec = min(run.AskLives, difficulties[b.Difficulty].Lives+2*k), min(run.AskSec, 15*k)
		run.Label = endlessLabel(day, k)
	default:
		fail(w, http.StatusBadRequest, "unknown mode")
		return
	}
	// Nightmare is played on a lap cube: same spec, but every arrow has to clear a full lap round the cube.
	run.Spec.Lap = difficulties[b.Difficulty].Nightmare
	run.Spec.Hydra = difficulties[b.Difficulty].Hydra
	// Bombs only where the app plays them: not on the shared daily and weekly cubes, nor Nightmare's lap cubes.
	run.Spec.Special = b.Special && !run.Spec.Lap && (b.Mode == "campaign" || b.Mode == "free" || b.Mode == "endless")
	run.Spec.NoLocks = run.Spec.Special && b.NoLocks
	if run.Free {
		a.store.mu.Lock()
		if c := a.store.cubeBySpec(run.Spec); c != nil && !run.Spec.Lap {
			run.Label, run.Mode = "Community · "+c.Title, "community"
			if c.State == stateTesting && c.Author == dev {
				run.Label = "Playtest · " + c.Title
			}
		}
		a.store.mu.Unlock()
	}
	switch b.Goal {
	case "", "pink":
	case "all":
		run.All, run.Label = true, run.Label+" · full clear"
	default:
		fail(w, http.StatusBadRequest, "unknown goal")
		return
	}
	if name, ok := cleanName(b.Name); ok && b.Name != "" {
		a.store.mu.Lock()
		changed := !d.NameLocked && d.Name != name
		if changed {
			d.Name = name
		}
		a.store.mu.Unlock()
		if changed {
			a.store.markDirty()
		}
	}
	a.store.mu.Lock()
	a.store.countStart(dev, d, run, a.now())
	a.store.mu.Unlock()
	a.mu.Lock()
	// Keep at most 5 open runs per player: starting a sixth drops the oldest.
	var mine []*Run
	for _, x := range a.runs {
		if x.Device == dev {
			mine = append(mine, x)
		}
	}
	for len(mine) >= 5 {
		old := 0
		for i := range mine {
			if mine[i].Started.Before(mine[old].Started) {
				old = i
			}
		}
		delete(a.runs, mine[old].ID)
		mine = append(mine[:old], mine[old+1:]...)
	}
	a.runs[run.ID] = run
	a.mu.Unlock()
	send(w, http.StatusOK, map[string]string{"run": run.ID})
}

func (a *App) finishRun(w http.ResponseWriter, r *http.Request) {
	dev, d, code := a.auth(r)
	if code != 0 {
		fail(w, code, "not signed in")
		return
	}
	if !a.limits.allow("finish:"+dev, 10, 10) {
		fail(w, http.StatusTooManyRequests, "slow down")
		return
	}
	var b struct {
		Moves [][2]int64
		Cubes [][][2]int64 // a speedrun's taps, cube by cube, instead of Moves (speedrun.go)
	}
	if !decode(w, r, 96<<10, &b) {
		return
	}
	a.mu.Lock()
	run := a.runs[r.PathValue("id")]
	if run != nil && run.Device == dev {
		delete(a.runs, run.ID) // single use, whatever the outcome
	} else {
		run = nil
	}
	a.mu.Unlock()
	if run == nil {
		fail(w, http.StatusNotFound, "run not found or already submitted")
		return
	}
	if run.Mode == "speedrun" {
		a.finishSpeedrun(w, dev, d, run, b.Cubes)
		return
	}
	serverMs := a.now().Sub(run.Started).Milliseconds()
	moves := make([]Move, len(b.Moves))
	for i, m := range b.Moves {
		moves[i] = Move{int(m[0]), m[1]}
	}
	diff := difficulties[run.Diff]
	if run.Lives > 0 && diff.Lives > 0 {
		diff.Lives = run.Lives
	}
	p := generate(run.Spec)
	rep, err := replay(p, diff, moves, run.All)
	if err != nil && run.Guess {
		// An endless cube from an app that doesn't say which one it is. If an earlier cube's result never got here,
		// the phone is on a later cube than the one we expected: try the next few before giving up.
		a.store.mu.Lock()
		e := a.store.db.Endless[run.Endless]
		seed, day, ok := int64(0), 0, e != nil && e.Device == dev
		if ok {
			seed, day = e.Seed, e.Day
		}
		a.store.mu.Unlock()
		for j := 1; ok && err != nil && j <= endlessLookahead; j++ {
			k := run.K + j
			spec, s := run.Spec, endlessSpec(seed, k)
			spec.N, spec.MaxLen, spec.Seed = s.N, s.MaxLen, s.Seed
			later := difficulties[run.Diff]
			if lives := min(run.AskLives, later.Lives+2*k); lives > 0 && later.Lives > 0 {
				later.Lives = lives
			}
			q := generate(spec)
			if r2, err2 := replay(q, later, moves, run.All); err2 == nil {
				p, rep, diff, err = q, r2, later, nil
				run.Spec, run.K, run.Label = spec, k, endlessLabel(day, k)
				run.Lives, run.BonusSec = later.Lives, min(run.AskSec, 15*k)
				if run.All {
					run.Label += " · full clear"
				}
			}
		}
	}
	if err != nil {
		a.rejectRun(w, dev, run, err)
		return
	}
	limit := diff.timeLimitSec(len(p.paths))
	if limit > 0 {
		limit += rep.Freezes*freezeSec + run.BonusSec
	}
	sc, xp := score(rep, run.Spec, diff, run.Free, limit, serverMs)
	entry := Score{RunID: run.ID, Device: dev, Score: sc, XP: xp, Label: run.Label, Difficulty: run.Diff, Arrows: rep.Cleared, Ms: rep.LastMs, Time: a.now().UnixMilli(),
		Mistakes: rep.Mistakes, Size: run.Spec.N, Powerups: rep.Powerups, Spec: run.Spec, Moves: b.Moves, Day: run.Day, Week: run.Week}

	why := suspicion(rep, moves, limit, serverMs)
	a.store.mu.Lock()
	if of := a.store.copyOf(dev, run.Spec, b.Moves); of != "" {
		why = append(why, "same taps at the same times as another player's run "+of)
	}
	if len(why) > 0 {
		if !d.Banned { // banned while this was being checked: their held runs were just cleared
			a.store.hold(Held{Score: entry, Reasons: why, Endless: run.Endless, Mode: run.Mode, App: run.App, Level: run.Level})
		}
		if run.Endless != "" {
			a.store.endlessCleared(run.Endless, run.K, d, dev, a.now().Unix(), true)
		}
		a.store.mu.Unlock()
		a.store.markDirty()
		log.Printf("hold %s run %s: %s", dev[:8], run.ID[:8], strings.Join(why, "; "))
		send(w, http.StatusOK, map[string]any{"status": "review", "score": sc, "xp": xp})
		return
	}
	before := playerLevel(d.XP)
	a.store.countWin(run, rep.Mistakes, min(rep.LastMs, serverMs), d.Runs == 0, a.now())
	d.credit(entry)
	a.store.afterRun(dev, d, entry, before, a.now())
	if run.Endless != "" {
		a.store.endlessCleared(run.Endless, run.K, d, dev, a.now().Unix(), false)
	}
	rank := a.store.addScore(entry)
	total := d.XP
	a.store.mu.Unlock()
	a.store.markDirty()
	send(w, http.StatusOK, map[string]any{"status": "accepted", "score": sc, "xp": xp, "rank": rank, "totalXp": total, "level": playerLevel(total)})
}

// rejectRun answers a run whose taps can't have happened.
func (a *App) rejectRun(w http.ResponseWriter, dev string, run *Run, err error) {
	log.Printf("reject %s run %s: %v", dev[:8], run.ID[:8], err)
	a.store.mu.Lock()
	ds, _ := a.store.statsFor(a.now())
	ds.Rejected++
	a.store.statsChanged = true
	a.store.mu.Unlock()
	fail(w, http.StatusUnprocessableEntity, "run did not verify: "+err.Error())
}

// ---------- admin ----------

func (a *App) admin(h http.HandlerFunc) http.HandlerFunc { return a.guarded(h, false) }

// guarded lets a request through with the admin token and, for the anonymous totals only, with the stats token.
func (a *App) guarded(h http.HandlerFunc, stats bool) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		ip, _ := a.clientIP(r)
		tok, _ := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
		ok := a.adminToken != "" && subtle.ConstantTimeCompare([]byte(tok), []byte(a.adminToken)) == 1
		if !ok && stats {
			ok = a.statsToken != "" && subtle.ConstantTimeCompare([]byte(tok), []byte(a.statsToken)) == 1
		}
		if !ok {
			if !a.limits.allow("adminfail:"+ipKey(ip), 5, 5) {
				fail(w, http.StatusTooManyRequests, "slow down")
				return
			}
			fail(w, http.StatusUnauthorized, "admin only")
			return
		}
		h(w, r)
	}
}

func (a *App) adminHeld(w http.ResponseWriter, r *http.Request) {
	a.store.mu.Lock()
	defer a.store.mu.Unlock()
	out := []map[string]any{}
	for _, h := range a.store.db.Held {
		name := ""
		if d := a.store.db.Devices[h.Score.Device]; d != nil {
			name = d.Name
		}
		out = append(out, map[string]any{"run": h.Score.RunID, "device": h.Score.Device, "name": name, "score": h.Score.Score, "label": h.Score.Label, "ms": h.Score.Ms, "reasons": h.Reasons})
	}
	send(w, http.StatusOK, out)
}

func (a *App) adminDecide(w http.ResponseWriter, r *http.Request) {
	var b struct{ Action string }
	if !decode(w, r, 256, &b) {
		return
	}
	if b.Action != "approve" && b.Action != "reject" {
		fail(w, http.StatusBadRequest, "action is approve or reject")
		return
	}
	a.store.mu.Lock()
	defer a.store.mu.Unlock()
	for i, h := range a.store.db.Held {
		if h.Score.RunID != r.PathValue("run") {
			continue
		}
		a.store.db.Held = append(a.store.db.Held[:i], a.store.db.Held[i+1:]...)
		if b.Action == "approve" {
			if d := a.store.db.Devices[h.Score.Device]; d != nil {
				before := playerLevel(d.XP)
				if h.Mode != "" { // held before the totals left held runs out: that one was counted when it came in
					a.store.countWin(&Run{Mode: h.Mode, Diff: h.Score.Difficulty, App: h.App, Level: h.Level}, h.Score.Mistakes, h.Score.Ms, d.Runs == 0, a.now())
				}
				d.credit(h.Score)
				a.store.afterRun(h.Score.Device, d, h.Score, before, a.now())
				if h.Speed != nil {
					a.store.addSpeed(*h.Speed) // a speedrun has a board of its own
				} else {
					a.store.addScore(h.Score)
				}
			}
		}
		if h.Endless != "" {
			a.store.endlessReviewed(h.Endless, b.Action == "approve", a.now().Unix())
		}
		a.store.markDirty()
		send(w, http.StatusOK, map[string]string{"ok": b.Action})
		return
	}
	fail(w, http.StatusNotFound, "no such held run")
}

func (a *App) adminDevices(w http.ResponseWriter, r *http.Request) {
	a.store.mu.Lock()
	defer a.store.mu.Unlock()
	out := []map[string]any{}
	for id, d := range a.store.db.Devices {
		out = append(out, map[string]any{"device": id, "name": d.Name, "code": d.Code, "xp": d.XP, "level": playerLevel(d.XP), "runs": d.Runs, "endlessBest": d.EndlessBest, "seen": int64(d.Seen) * 86400,
			"banned": d.Banned, "dev": d.Dev, "created": d.Created})
	}
	send(w, http.StatusOK, out)
}

// adminStats is how many players there are: everyone who turned rankings on, and those with a verified run.
func (a *App) adminStats(w http.ResponseWriter, r *http.Request) {
	a.store.mu.Lock()
	defer a.store.mu.Unlock()
	banned, fresh, live, review, testing, hidden := 0, 0, 0, 0, 0, 0
	for _, c := range a.store.db.Cubes {
		switch {
		case c.State == stateReview:
			review++
		case c.State == stateTesting:
			testing++
		case c.Hidden:
			hidden++
		default:
			live++
		}
	}
	reported := map[string]bool{}
	for _, rp := range a.store.db.Reports {
		reported[rp.Code] = true
	}
	for _, d := range a.store.db.Devices {
		if d.Banned {
			banned++
		}
		if d.Created > a.now().Unix()-7*86400 {
			fresh++
		}
	}
	send(w, http.StatusOK, map[string]int{"registered": len(a.store.db.Devices), "ranked": a.store.ranked(), "banned": banned,
		"newLast7Days": fresh, "heldRuns": len(a.store.db.Held), "cubesLive": live, "cubesReview": review, "cubesTesting": testing,
		"cubesHidden": hidden, "reportedBios": len(reported), "clubs": len(a.store.db.Clubs)})
}

func (a *App) adminDevice(w http.ResponseWriter, r *http.Request) {
	var b struct {
		Banned *bool
		Name   *string
		Dev    *bool
		// A correction by hand: what a bug cost a player, or what they shouldn't have. The server has nothing to check
		// it against, so it is the admin's word. EndlessBest is set as given, up or down; AddXP and AddRuns are added
		// to the totals, or taken off when negative (never below zero).
		EndlessBest, AddXP, AddRuns *int
	}
	if !decode(w, r, 512, &b) {
		return
	}
	for _, v := range []struct {
		n        *int
		min, max int
	}{{b.EndlessBest, 0, 100_000}, {b.AddXP, -10_000_000, 10_000_000}, {b.AddRuns, -100_000, 100_000}} {
		if v.n != nil && (*v.n < v.min || *v.n > v.max) {
			fail(w, http.StatusBadRequest, "bad adjustment")
			return
		}
	}
	a.store.mu.Lock()
	defer a.store.mu.Unlock()
	d := a.store.db.Devices[r.PathValue("id")]
	if d == nil {
		fail(w, http.StatusNotFound, "no such device")
		return
	}
	if b.Banned != nil {
		d.Banned = *b.Banned
		if d.Banned { // nobody needs to review a banned player's runs
			a.store.db.Held = slices.DeleteFunc(a.store.db.Held, func(h Held) bool { return h.Score.Device == r.PathValue("id") })
		}
	}
	if b.Dev != nil {
		d.Dev = *b.Dev
	}
	if b.Name != nil {
		n, ok := cleanName(*b.Name)
		if !ok {
			fail(w, http.StatusBadRequest, "bad name")
			return
		}
		d.Name, d.NameLocked = n, true // an admin's rename sticks: the app sends its own name with every run
	}
	if b.EndlessBest != nil || b.AddXP != nil || b.AddRuns != nil {
		if b.EndlessBest != nil {
			d.EndlessBest = *b.EndlessBest
			// An open run already past the new best would put it straight back with its next cube.
			for _, e := range a.store.db.Endless {
				if e.Device == r.PathValue("id") && e.Day == 0 && e.Cleared > d.EndlessBest {
					e.Held = true
				}
			}
		}
		if b.AddXP != nil {
			d.XP = max(0, d.XP+*b.AddXP)
		}
		if b.AddRuns != nil {
			d.Runs = max(0, d.Runs+*b.AddRuns)
		}
		log.Printf("admin: adjusted %s: endless best %d, %d XP, %d runs", r.PathValue("id")[:min(8, len(r.PathValue("id")))], d.EndlessBest, d.XP, d.Runs)
	}
	a.store.markDirty()
	send(w, http.StatusOK, map[string]any{"name": d.Name, "banned": d.Banned, "dev": d.Dev, "endlessBest": d.EndlessBest, "xp": d.XP, "runs": d.Runs})
}

// ---------- wiring ----------

func (a *App) routes() http.Handler {
	m := http.NewServeMux()
	m.HandleFunc("GET /healthz", func(w http.ResponseWriter, r *http.Request) {
		out := map[string]any{"ok": true}
		if buildID != "" {
			out["build"] = buildID
		}
		send(w, 200, out)
	})
	m.HandleFunc("GET /v1/whoami", func(w http.ResponseWriter, r *http.Request) {
		ip, via := a.clientIP(r)
		send(w, 200, map[string]any{"ip": ip, "viaProxy": via})
	})
	m.HandleFunc("GET /v1/leaderboard", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "public, max-age=5")
		send(w, 200, a.store.board())
	})
	m.HandleFunc("GET /v1/runs/{id}/replay", func(w http.ResponseWriter, r *http.Request) {
		if rp := a.store.replayOf(r.PathValue("id")); rp != nil {
			w.Header().Set("Cache-Control", "public, max-age=3600")
			send(w, 200, rp)
			return
		}
		fail(w, http.StatusNotFound, "no replay for that run")
	})
	m.HandleFunc("GET /v1/daily/{day}", func(w http.ResponseWriter, r *http.Request) {
		day, err := strconv.Atoi(r.PathValue("day"))
		if err != nil || day < 0 || day > 1_000_000 {
			fail(w, http.StatusBadRequest, "bad day")
			return
		}
		w.Header().Set("Cache-Control", "public, max-age=10")
		send(w, 200, map[string]any{"day": day, "scores": a.store.daily(day)})
	})
	m.HandleFunc("GET /v1/weekly/{week}", func(w http.ResponseWriter, r *http.Request) {
		week, err := strconv.Atoi(r.PathValue("week"))
		if err != nil || week < 0 || week > 200_000 {
			fail(w, http.StatusBadRequest, "bad week")
			return
		}
		w.Header().Set("Cache-Control", "public, max-age=10")
		send(w, 200, map[string]any{"week": week, "scores": a.store.weekly(week)})
	})
	m.HandleFunc("GET /v1/me", func(w http.ResponseWriter, r *http.Request) {
		_, d, code := a.auth(r)
		if code != 0 {
			fail(w, code, "not signed in")
			return
		}
		a.store.mu.Lock()
		out := map[string]any{"code": d.Code, "name": d.Name, "xp": d.XP, "level": playerLevel(d.XP), "public": d.Profile != nil && d.Profile.Public,
			"bio": d.Bio, "bioHidden": d.BioHidden, "bioLocked": d.BioLocked, "invitedBy": d.InvitedBy, "invited": d.Invited, "rewards": d.Rewards}
		a.store.mu.Unlock()
		send(w, 200, out)
	})
	m.HandleFunc("GET /v1/friends", func(w http.ResponseWriter, r *http.Request) {
		var codes []string
		for _, c := range strings.Split(r.URL.Query().Get("codes"), ",") {
			if c = strings.ToUpper(strings.TrimSpace(c)); len(c) == 8 {
				codes = append(codes, c)
			}
		}
		// A list longer than the cap is cut, not refused: a refusal showed the player no friends at all.
		if len(codes) > maxFriends {
			codes = codes[:maxFriends]
		}
		// No app sends its token here, so this stays open to anyone with a code. Codes nobody has cost extra: a friends
		// list has a few at most, someone trying codes has almost only those.
		ip, _ := a.clientIP(r)
		key := "friendmiss:" + ipKey(ip)
		if !a.limits.spend(key, 300, 30, 0) {
			fail(w, http.StatusTooManyRequests, "slow down")
			return
		}
		found, unknown := a.store.friends(codes)
		a.limits.spend(key, 300, 30, float64(unknown))
		w.Header().Set("Cache-Control", "public, max-age=10")
		send(w, 200, map[string]any{"friends": found})
	})
	m.HandleFunc("POST /v1/friends/{code}", a.friendAdd)
	m.HandleFunc("DELETE /v1/friends/{code}", a.friendDrop)
	m.HandleFunc("GET /v1/me/friends", a.myFriends)
	m.HandleFunc("POST /v1/friends/{code}/note", a.sendNote)
	m.HandleFunc("DELETE /v1/me/inbox/{id}", a.dropNote)
	m.HandleFunc("POST /v1/me/bio", a.setBio)
	m.HandleFunc("POST /v1/report/{code}", a.report)
	m.HandleFunc("GET /v1/me/league", a.myLeague)
	m.HandleFunc("POST /v1/me/invited-by/{code}", a.invitedBy)
	m.HandleFunc("POST /v1/me/rewards", a.claimRewards)
	m.HandleFunc("GET /v1/admin/reports", a.admin(a.adminReports))
	m.HandleFunc("POST /v1/admin/reports/{code}", a.admin(a.adminReport))
	m.HandleFunc("POST /v1/cubes", a.publishCube)
	m.HandleFunc("GET /v1/cubes", a.listCubes)
	m.HandleFunc("POST /v1/cubes/{id}/like", a.likeCube)
	m.HandleFunc("DELETE /v1/cubes/{id}/like", a.likeCube)
	m.HandleFunc("POST /v1/cubes/{id}/report", a.reportCube)
	m.HandleFunc("POST /v1/cubes/{id}/rate", a.rateCube)
	m.HandleFunc("DELETE /v1/cubes/{id}", a.removeCube)
	m.HandleFunc("GET /v1/admin/cubes", a.admin(a.adminCubes))
	m.HandleFunc("POST /v1/admin/cubes/{id}", a.admin(a.adminCube))
	m.HandleFunc("GET /v1/admin/settings", a.admin(a.adminSettings))
	m.HandleFunc("POST /v1/admin/settings", a.admin(a.adminSettings))
	m.HandleFunc("GET /admin", a.adminPage)
	m.HandleFunc("POST /v1/clubs", a.createClub)
	m.HandleFunc("POST /v1/clubs/{code}/join", a.joinClub)
	m.HandleFunc("POST /v1/me/club/leave", a.leaveClubHandler)
	m.HandleFunc("DELETE /v1/me/club/members/{code}", a.kickClubMember)
	m.HandleFunc("GET /v1/me/club", a.myClub)
	m.HandleFunc("GET /v1/admin/clubs", a.admin(a.adminClubs))
	m.HandleFunc("POST /v1/admin/clubs/{code}", a.admin(a.adminClub))
	m.HandleFunc("POST /v1/crash", a.crashReport)
	m.HandleFunc("GET /v1/admin/crashes", a.admin(a.adminCrashes))
	m.HandleFunc("DELETE /v1/admin/crashes/{id}", a.admin(a.adminDropCrash))
	m.HandleFunc("POST /v1/feedback", a.sendFeedback)
	m.HandleFunc("POST /v1/mood", a.sendMood)
	m.HandleFunc("POST /v1/levelvote", a.sendLevelVote)
	m.HandleFunc("POST /v1/poll", a.votePoll)
	m.HandleFunc("GET /v1/news", a.news)
	m.HandleFunc("POST /v1/habits", a.sendHabits)
	m.HandleFunc("GET /v1/admin/feedback", a.admin(a.adminFeedback))
	m.HandleFunc("DELETE /v1/admin/feedback/{id}", a.admin(a.adminDropFeedback))
	m.HandleFunc("POST /v1/admin/poll", a.admin(a.adminPoll))
	m.HandleFunc("POST /v1/admin/support", a.admin(a.adminSupport))
	m.HandleFunc("POST /v1/testers", a.testerSignup)
	m.HandleFunc("GET /v1/testers", a.testerCount)
	m.HandleFunc("GET /v1/admin/testers", a.admin(a.adminTesters))
	m.HandleFunc("DELETE /v1/admin/testers/{email}", a.admin(a.adminDropTester))
	m.HandleFunc("GET /v1/stats", a.stats)
	m.HandleFunc("GET /v1/world", a.worldState)
	m.HandleFunc("POST /v1/world/tap", a.worldTap)
	m.HandleFunc("GET /v1/profile/{code}", a.profile)
	m.HandleFunc("POST /v1/me/profile", a.setProfile)
	m.HandleFunc("POST /v1/endless", a.startEndless)
	m.HandleFunc("GET /v1/endless", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "public, max-age=10")
		send(w, 200, map[string]any{"players": a.store.endlessBoard(0)})
	})
	m.HandleFunc("GET /v1/endless/{day}", func(w http.ResponseWriter, r *http.Request) {
		day, err := strconv.Atoi(r.PathValue("day"))
		if err != nil || day < 1 || day > 1_000_000 {
			fail(w, http.StatusBadRequest, "bad day")
			return
		}
		w.Header().Set("Cache-Control", "public, max-age=10")
		send(w, 200, map[string]any{"day": day, "players": a.store.endlessBoard(day)})
	})
	m.HandleFunc("GET /v1/speedrun/{day}", a.speedDay)
	m.HandleFunc("POST /v1/register", a.register)
	m.HandleFunc("POST /v1/runs", a.startRun)
	m.HandleFunc("POST /v1/runs/{id}/finish", a.finishRun)
	m.HandleFunc("GET /v1/admin/held", a.admin(a.adminHeld))
	m.HandleFunc("POST /v1/admin/held/{run}", a.admin(a.adminDecide))
	m.HandleFunc("GET /v1/admin/stats", a.admin(a.adminStats))
	m.HandleFunc("GET /v1/admin/analytics", a.guarded(a.adminAnalytics, true))
	m.HandleFunc("GET /v1/admin/devices", a.admin(a.adminDevices))
	m.HandleFunc("POST /v1/admin/devices/{id}", a.admin(a.adminDevice))
	m.HandleFunc("DELETE /v1/admin/devices/{id}", a.admin(a.adminDropDevice))
	m.HandleFunc("GET /v1/admin/inactive", a.admin(a.adminInactive))
	m.HandleFunc("POST /v1/admin/inactive", a.admin(a.adminInactive))
	return a.wrap(m)
}

// tokenFrom reads a bearer token from the environment variable, else from the file beside the binary, creating it
// (0600) on first start: ADMIN_TOKEN and admin.token for the admin API, STATS_TOKEN and stats.token for the key that
// only reads the anonymous totals.
func tokenFrom(env, file string) string {
	if t := os.Getenv(env); len(t) >= 24 {
		return t
	}
	if b, err := os.ReadFile(file); err == nil && len(strings.TrimSpace(string(b))) >= 24 {
		return strings.TrimSpace(string(b))
	}
	t := randID(32)
	if err := os.WriteFile(file, []byte(t+"\n"), 0o600); err != nil {
		log.Printf("could not write %s, that token is disabled: %v", file, err)
		return ""
	}
	log.Printf("created %s: use it as a bearer token", file)
	return t
}

// How long a started run may stay open. A level put down in the evening and finished the next day still counts:
// at three hours, as it was, its result was refused, and for an endless run that used to end the counting.
const openRunFor = 48 * time.Hour

func (a *App) janitor() {
	for range time.Tick(10 * time.Minute) {
		a.mu.Lock()
		for id, r := range a.runs {
			if a.now().Sub(r.Started) > openRunFor {
				delete(a.runs, id)
			}
		}
		a.mu.Unlock()
		a.store.pruneEndless(a.now().Unix())
		if a.store.pruneSpeed(a.now()) {
			a.store.markDirty()
		}
		a.cleanAccounts()
		if a.store.pruneFeedback(a.now()) {
			a.store.markDirty()
		}
		a.store.mu.Lock()
		gone := a.store.pruneCubes(a.now().Unix())
		a.store.mu.Unlock()
		if gone {
			a.store.markDirty()
		}
	}
}

func main() {
	store, err := openStore("cubit-db.json")
	if err != nil {
		log.Fatal("cubit-db.json is unreadable, refusing to start so it isn't overwritten: ", err)
	}
	go store.saver()
	go store.statsSaver()
	go store.backups()
	var proxyIP net.IP
	if v := strings.TrimSpace(os.Getenv("CUBIT_PROXY_IP")); v != "" {
		if proxyIP = net.ParseIP(v); proxyIP == nil {
			log.Fatalf("CUBIT_PROXY_IP is not an IP address: %q", v)
		}
	}
	a := &App{store: store, limits: newLimiter(), adminToken: tokenFrom("ADMIN_TOKEN", "admin.token"), statsToken: tokenFrom("STATS_TOKEN", "stats.token"),
		allowDirect: os.Getenv("CUBIT_ALLOW_DIRECT") == "1", serverIP: os.Getenv("SERVER_IP"), proxyIP: proxyIP, now: time.Now, runs: store.takeOpen()}
	go a.janitor()
	a.worldNext = make(chan int64, 1)
	go a.worldSeeds()

	port := os.Getenv("SERVER_PORT")
	if port == "" {
		port = "2512"
	}
	srv := &http.Server{Addr: ":" + port, Handler: a.routes(), ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 10 * time.Second,
		WriteTimeout: 10 * time.Second, IdleTimeout: 60 * time.Second, MaxHeaderBytes: 8 << 10}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	go func() {
		log.Printf("Cubit leaderboard on :%s (public %s)", port, publicURL)
		if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Fatal(err)
		}
	}()
	<-ctx.Done()
	shut, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	srv.Shutdown(shut)
	// Runs being played right now go into the file, so a restart (every deploy is one) doesn't cost anyone the
	// level they are on. openStore's caller picks them up again.
	a.mu.Lock()
	open := make(map[string]*Run, len(a.runs))
	for id, r := range a.runs {
		open[id] = r
	}
	a.mu.Unlock()
	store.mu.Lock()
	store.db.Open = open
	store.mu.Unlock()
	if err := store.save(); err != nil {
		log.Println("final save failed:", err)
	}
	log.Println("stopped, data saved")
}
