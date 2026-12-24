package main

import (
	"net/http"
	"strconv"
	"testing"
	"time"
)

// playOut plays a cube greedily under the full rules (locks, two-way arrows, chain reactions), bombs first if asked,
// the pink arrow last of all.
func playOut(p *Puzzle, bombsFirst bool) [][2]int64 {
	occ := occupancy(p)
	start := append([]int(nil), occ...)
	gone := make([]bool, len(p.paths))
	var moves [][2]int64
	ms := int64(0)
	for {
		pick := -1
		for a := range p.paths {
			if gone[a] || a == 0 || !p.free(a, occ, gone) {
				continue
			}
			if pick < 0 || bombsFirst && p.bombs[a] && !p.bombs[pick] {
				pick = a
			}
		}
		if pick < 0 {
			if !gone[0] && p.free(0, occ, gone) {
				pick = 0
			} else {
				return moves
			}
		}
		ms += 400 + int64(len(moves)%7)*137
		moves = append(moves, [2]int64{int64(pick), ms})
		for _, a := range p.cleared(pick, start, gone) {
			gone[a] = true
			for _, c := range p.paths[a] {
				occ[c] = -1
			}
		}
		if pick == 0 {
			return moves
		}
	}
}

func TestSpecialRunReplays(t *testing.T) {
	spec := LevelSpec{N: 14, MaxLen: 10, Seed: 4242, Special: true}
	p := generate(spec)
	for _, bombsFirst := range []bool{true, false} {
		moves := playOut(p, bombsFirst)
		if moves[len(moves)-1][0] != 0 {
			t.Fatalf("stuck before the pink arrow (bombs first %v)", bombsFirst)
		}
		r, err := replay(p, difficulties["Zen"], toMoves(moves), true)
		if err != nil {
			t.Fatal(err)
		}
		if bombsFirst && r.Cleared <= len(moves) {
			t.Fatalf("bombs cleared nothing extra: %d cleared in %d taps", r.Cleared, len(moves))
		}
	}
	moves := playOut(p, true)
	// The same taps on the plain cube hit arrows the blasts would have cleared.
	if _, err := replay(generate(LevelSpec{N: 14, MaxLen: 10, Seed: 4242}), difficulties["Zen"], toMoves(moves), true); err == nil {
		t.Fatal("special run verified on a plain cube")
	}
	// Zen's take-back puts a bomb's whole blast back.
	first := -1
	for i, m := range moves {
		if p.bombs[m[0]] {
			first = i
			break
		}
	}
	withUndo := append(append(append([][2]int64{}, moves[:first+1]...), [2]int64{undoTap, moves[first][1] + 1}, [2]int64{moves[first][0], moves[first][1] + 2}), moves[first+1:]...)
	for i := first + 3; i < len(withUndo); i++ {
		withUndo[i][1] += 2
	}
	r1, _ := replay(p, difficulties["Zen"], toMoves(moves), true)
	r2, err := replay(p, difficulties["Zen"], toMoves(withUndo), true)
	if err != nil || r2.Cleared != r1.Cleared {
		t.Fatalf("undo of a bomb: %v, cleared %d want %d", err, r2.Cleared, r1.Cleared)
	}
}

func TestLockedArrowBumpsUntilItsKeyIsGone(t *testing.T) {
	p := generate(LevelSpec{N: 14, MaxLen: 10, Seed: 4242, Special: true})
	occ := make([]int, p.cube.size)
	for i := range occ {
		occ[i] = -1
	}
	gone := make([]bool, len(p.paths))
	for a, k := range p.keys {
		if k >= 0 {
			if p.free(a, occ, gone) {
				t.Fatal("locked arrow free with its key still there")
			}
			gone[k] = true
			if !p.free(a, occ, gone) {
				t.Fatal("locked arrow stuck on an empty board after its key left")
			}
			return
		}
	}
	t.Fatal("no locked arrow in the cube")
}

func TestSpecialsOnlyWhereAsked(t *testing.T) {
	h := newHarness(t)
	_, reg := h.call("POST", "/v1/register", "", map[string]string{"name": "Boom"})
	tok := reg["token"].(string)
	spec := LevelSpec{N: 14, MaxLen: 10, Seed: 4242, Special: true}
	_, st := h.call("POST", "/v1/runs", tok, map[string]any{"mode": "free", "n": 14, "maxLen": 10, "seed": 4242, "special": true, "difficulty": "Zen"})
	h.now = h.now.Add(5 * time.Minute)
	if code, out := h.call("POST", "/v1/runs/"+st["run"].(string)+"/finish", tok, map[string]any{"moves": playOut(generate(spec), true)}); code != 200 || out["status"] != "accepted" {
		t.Fatalf("special run: %d %v", code, out)
	}
	day := int(h.now.Unix() / 86400)
	h.now = h.now.Add(time.Minute)
	_, st = h.call("POST", "/v1/runs", tok, map[string]any{"mode": "daily", "day": day, "special": true, "difficulty": "Zen"})
	h.app.mu.Lock()
	special := h.app.runs[st["run"].(string)].Spec.Special
	h.app.mu.Unlock()
	if special {
		t.Fatal("daily run got special arrows")
	}
}

func TestEndlessRunCountsVerifiedCubes(t *testing.T) {
	h := newHarness(t)
	_, reg := h.call("POST", "/v1/register", "", map[string]string{"name": "Runner"})
	tok := reg["token"].(string)
	for _, daily := range []bool{false, true} {
		_, e := h.call("POST", "/v1/endless", tok, map[string]any{"daily": daily})
		id := e["id"].(string)
		seed, _ := strconv.ParseInt(e["seed"].(string), 10, 64)
		if daily && seed != dailyEndlessSeed(int(h.now.Unix()/86400)) {
			t.Fatal("daily endless got its own seed")
		}
		for k := 0; k < 3; k++ {
			h.now = h.now.Add(time.Minute)
			// As the app does: special arrows from 11×11 up (LevelSpec.special's default).
			_, st := h.call("POST", "/v1/runs", tok, map[string]any{"mode": "endless", "endless": id, "special": endlessSpec(seed, k).N >= 11, "difficulty": "Easy", "lives": 99})
			h.app.mu.Lock()
			run := h.app.runs[st["run"].(string)]
			h.app.mu.Unlock()
			if run.K != k || run.Lives != 5+2*k { // lives are capped at the mode's plus two a cube
				t.Fatalf("cube %d: k %d lives %d", k, run.K, run.Lives)
			}
			spec := endlessSpec(seed, k)
			spec.Special = spec.N >= 11
			h.now = h.now.Add(2 * time.Minute)
			if code, out := h.call("POST", "/v1/runs/"+run.ID+"/finish", tok, map[string]any{"moves": playOut(generate(spec), false)}); code != 200 || out["status"] != "accepted" {
				t.Fatalf("cube %d: %d %v", k, code, out)
			}
		}
	}
	_, all := h.call("GET", "/v1/endless", "", nil)
	if p := all["players"].([]any); len(p) != 1 || p[0].(map[string]any)["cubes"] != float64(3) {
		t.Fatalf("endless board: %v", all)
	}
	code, today := h.call("GET", "/v1/endless/"+strconv.Itoa(int(h.now.Unix()/86400)), "", nil)
	if p := today["players"].([]any); code != 200 || len(p) != 1 || p[0].(map[string]any)["cubes"] != float64(3) {
		t.Fatalf("daily endless board: %d %v", code, today)
	}
	// Someone else's endless run can't be played.
	_, reg2 := h.call("POST", "/v1/register", "", map[string]string{"name": "Other"})
	_, e := h.call("POST", "/v1/endless", tok, map[string]any{})
	if code, _ := h.call("POST", "/v1/runs", reg2["token"].(string), map[string]any{"mode": "endless", "endless": e["id"], "difficulty": "Easy"}); code != http.StatusNotFound {
		t.Fatalf("played another player's endless run: %d", code)
	}
}

func TestPublicProfileIsOptIn(t *testing.T) {
	h := newHarness(t)
	_, reg := h.call("POST", "/v1/register", "", map[string]string{"name": "Shown"})
	tok := reg["token"].(string)
	_, me := h.call("GET", "/v1/me", tok, nil)
	code := me["code"].(string)
	if c, _ := h.call("GET", "/v1/profile/"+code, "", nil); c != 404 {
		t.Fatalf("profile visible before opting in: %d", c)
	}
	if c, _ := h.call("POST", "/v1/me/profile", tok, map[string]any{"public": true, "badges": []string{"FIRST", "<script>"}}); c != 400 {
		t.Fatalf("bad badge accepted: %d", c)
	}
	h.call("POST", "/v1/me/profile", tok, map[string]any{"public": true, "badges": []string{"FIRST", "CHAIN"}, "streak": 4})
	c, p := h.call("GET", "/v1/profile/"+code, "", nil)
	if c != 200 || p["name"] != "Shown" || len(p["badges"].([]any)) != 2 || p["streak"] != float64(4) {
		t.Fatalf("profile: %d %v", c, p)
	}
	h.call("POST", "/v1/me/profile", tok, map[string]any{"public": false})
	if c, _ := h.call("GET", "/v1/profile/"+code, "", nil); c != 404 {
		t.Fatalf("profile still visible after opting out: %d", c)
	}
}

func TestStatsAndCORS(t *testing.T) {
	h := newHarness(t)
	h.call("POST", "/v1/register", "", map[string]string{"name": "One"})
	res, err := http.Get(h.srv.URL + "/v1/stats")
	if err != nil {
		t.Fatal(err)
	}
	res.Body.Close()
	if res.Header.Get("Access-Control-Allow-Origin") != "*" {
		t.Fatal("stats not readable from the website")
	}
	_, st := h.call("GET", "/v1/stats", "", nil)
	if st["registered"] != float64(1) || st["players"] != float64(0) {
		t.Fatalf("stats: %v", st)
	}
	req, _ := http.NewRequest("GET", h.srv.URL+"/v1/admin/stats", nil)
	res, _ = http.DefaultClient.Do(req)
	res.Body.Close()
	if res.Header.Get("Access-Control-Allow-Origin") != "" {
		t.Fatal("admin endpoints open to other sites")
	}
}

// Without locks (app 1.7.4+) a cube keeps its arrows, bombs, two-way arrows and wormholes; a formerly locked arrow
// leaves as soon as its way out is clear.
func TestNoLocksKeepsTheCube(t *testing.T) {
	locked := generate(LevelSpec{N: 14, MaxLen: 10, Seed: 4242, Special: true})
	open := generate(LevelSpec{N: 14, MaxLen: 10, Seed: 4242, Special: true, NoLocks: true})
	if open.keys != nil {
		t.Fatal("no-locks cube still has locks")
	}
	if len(open.paths) != len(locked.paths) {
		t.Fatal("dropping the locks changed the arrows")
	}
	for a := range open.paths {
		if open.bombs[a] != locked.bombs[a] || open.twoWay[a] != locked.twoWay[a] || open.dirs[a] != locked.dirs[a] {
			t.Fatalf("arrow %d changed", a)
		}
	}
	for c := range open.warp {
		if open.warp[c] != locked.warp[c] {
			t.Fatal("dropping the locks moved a wormhole")
		}
	}
	occ := make([]int, open.cube.size)
	for i := range occ {
		occ[i] = -1
	}
	gone := make([]bool, len(open.paths))
	for a, k := range locked.keys {
		if k >= 0 && !open.free(a, occ, gone) {
			t.Fatal("formerly locked arrow stuck on an empty board")
		}
	}
	moves := playOut(open, true)
	if moves[len(moves)-1][0] != 0 {
		t.Fatal("no-locks cube stuck before the pink arrow")
	}
	if _, err := replay(open, difficulties["Zen"], toMoves(moves), true); err != nil {
		t.Fatal(err)
	}
}

func TestNoLocksOnlyWhenAsked(t *testing.T) {
	h := newHarness(t)
	_, reg := h.call("POST", "/v1/register", "", map[string]string{"name": "Keys"})
	tok := reg["token"].(string)
	spec := func(body map[string]any) LevelSpec {
		_, st := h.call("POST", "/v1/runs", tok, body)
		h.app.mu.Lock()
		defer h.app.mu.Unlock()
		return h.app.runs[st["run"].(string)].Spec
	}
	if s := spec(map[string]any{"mode": "free", "n": 14, "maxLen": 10, "seed": 1, "special": true, "difficulty": "Zen"}); s.NoLocks {
		t.Fatal("an older app's run lost its locks")
	}
	if s := spec(map[string]any{"mode": "free", "n": 14, "maxLen": 10, "seed": 1, "special": true, "noLocks": true, "difficulty": "Zen"}); !s.NoLocks {
		t.Fatal("a new app's run kept its locks")
	}
	if s := spec(map[string]any{"mode": "free", "n": 14, "maxLen": 10, "seed": 1, "noLocks": true, "difficulty": "Zen"}); s.NoLocks {
		t.Fatal("no-locks on a plain cube")
	}
}

// Issue 7: the 2026-11-20 daily endless cube 9 led the second-last arrow's way out, through a wormhole, into the pink
// one, which Clear all keeps for last. Wormholes now keep every cube clearable pink last.
func TestWormholesLeavePinkLast(t *testing.T) {
	for day := 20770; day < 20790; day++ {
		for k := 0; k < 12; k++ {
			s := endlessSpec(dailyEndlessSeed(day), k)
			s.Special, s.NoLocks = true, true
			if !solvable(generate(s)) {
				t.Errorf("day %d cube %d: can't be cleared pink last", day, k)
			}
		}
	}
}

// A cube whose result never reaches the server (the phone was offline, the open run timed out during a long pause,
// the server restarted) must not end the counting: the run goes on with the next cube.
func TestEndlessRunSurvivesALostCube(t *testing.T) {
	for _, sendsK := range []bool{false, true} { // apps before 1.12.1 don't say which cube they are on
		h := newHarness(t)
		_, reg := h.call("POST", "/v1/register", "", map[string]string{"name": "Runner"})
		tok := reg["token"].(string)
		_, e := h.call("POST", "/v1/endless", tok, map[string]any{})
		id := e["id"].(string)
		seed, _ := strconv.ParseInt(e["seed"].(string), 10, 64)
		play := func(k int, finish bool) (int, map[string]any) {
			h.now = h.now.Add(time.Minute)
			spec := endlessSpec(seed, k)
			spec.Special = spec.N >= 11
			body := map[string]any{"mode": "endless", "endless": id, "special": spec.Special, "difficulty": "Easy", "lives": 5}
			if sendsK {
				body["k"] = k
			}
			code, st := h.call("POST", "/v1/runs", tok, body)
			if code != 200 || !finish {
				return code, st
			}
			h.now = h.now.Add(10 * time.Minute)
			return h.call("POST", "/v1/runs/"+st["run"].(string)+"/finish", tok, map[string]any{"moves": playOut(generate(spec), false)})
		}
		accepted := func(k int) {
			t.Helper()
			if code, out := play(k, true); code != 200 || out["status"] != "accepted" {
				t.Fatalf("sendsK %v, cube %d: %d %v", sendsK, k, code, out)
			}
		}
		accepted(0)
		play(1, false) // opened, never finished
		accepted(2)
		accepted(3)
		// Three cubes in a row that never reached the server at all, then back online.
		accepted(7)
		accepted(8)
		// Only cubes the server saw cleared count: 0, 2, 3, 7 and 8.
		_, all := h.call("GET", "/v1/endless", "", nil)
		if p := all["players"].([]any); len(p) != 1 || p[0].(map[string]any)["cubes"] != float64(5) {
			t.Fatalf("sendsK %v, endless board: %v", sendsK, all)
		}
		// A cube counts once: going back to one that is already booked is refused or doesn't verify.
		if code, out := play(3, true); code == 200 && out["status"] == "accepted" {
			t.Fatalf("sendsK %v: cube 3 counted twice", sendsK)
		}
	}
}

// One cube held for review used to take the whole run off the boards for good, also once it was approved.
func TestEndlessRunIsBackOnTheBoardOnceItsHeldCubeIsApproved(t *testing.T) {
	h := newHarness(t)
	_, reg := h.call("POST", "/v1/register", "", map[string]string{"name": "Runner"})
	tok := reg["token"].(string)
	_, e := h.call("POST", "/v1/endless", tok, map[string]any{})
	id := e["id"].(string)
	seed, _ := strconv.ParseInt(e["seed"].(string), 10, 64)
	play := func(k int, wait time.Duration) map[string]any {
		h.now = h.now.Add(time.Minute)
		_, st := h.call("POST", "/v1/runs", tok, map[string]any{"mode": "endless", "endless": id, "k": k, "difficulty": "Easy"})
		h.now = h.now.Add(wait)
		code, out := h.call("POST", "/v1/runs/"+st["run"].(string)+"/finish", tok, map[string]any{"moves": playOut(generate(endlessSpec(seed, k)), false)})
		if code != 200 {
			t.Fatalf("cube %d: %d %v", k, code, out)
		}
		return out
	}
	cubes := func() float64 {
		_, all := h.call("GET", "/v1/endless", "", nil)
		if p := all["players"].([]any); len(p) == 1 {
			return p[0].(map[string]any)["cubes"].(float64)
		}
		return 0
	}
	play(0, 10*time.Minute)
	if out := play(1, time.Second); out["status"] != "review" { // far too fast for its taps
		t.Fatalf("cube 1 wasn't held: %v", out)
	}
	play(2, 10*time.Minute)
	if cubes() != 1 {
		t.Fatalf("a run under review is on the board with %v cubes", cubes())
	}
	h.app.store.mu.Lock()
	held := h.app.store.db.Held[0].Score.RunID
	h.app.store.mu.Unlock()
	if code, _ := h.call("POST", "/v1/admin/held/"+held, "admin-token-for-tests-123456", map[string]string{"action": "approve"}); code != 200 {
		t.Fatalf("approve: %d", code)
	}
	if cubes() != 3 {
		t.Fatalf("approved, the run has %v cubes on the board, not 3", cubes())
	}
}

// Runs in play are kept over a restart: the map goes into the file and comes back out of it.
func TestOpenRunsSurviveARestart(t *testing.T) {
	file := t.TempDir() + "/db.json"
	st, _ := openStore(file)
	started := time.Unix(1_800_000_000, 0).UTC()
	st.db.Open = map[string]*Run{"abc": {ID: "abc", Device: "dev", Diff: "Easy", Spec: endlessSpec(5, 9), Endless: "e1", K: 9, Lives: 7, Started: started}}
	if err := st.save(); err != nil {
		t.Fatal(err)
	}
	st2, err := openStore(file)
	if err != nil {
		t.Fatal(err)
	}
	runs := st2.takeOpen()
	if r := runs["abc"]; r == nil || r.K != 9 || r.Lives != 7 || r.Spec != endlessSpec(5, 9) || !r.Started.Equal(started) {
		t.Fatalf("open run after a restart: %+v", r)
	}
	if st2.db.Open != nil || len(st.takeOpen()) != 1 || len(st.takeOpen()) != 0 {
		t.Fatal("open runs stayed in the store after being handed over")
	}
}
