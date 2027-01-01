package main

import (
	"strconv"
	"testing"
	"time"
)

// The day's cubes, pinned against SpeedrunTest.kt.
func TestSpeedrunMatchesApp(t *testing.T) {
	for k, want := range []int64{-4261576538195084328, 3934454356063130242, -6903327684014224217} {
		if got := int64(fingerprint(generate(speedSpec(20820, k)))); got != want {
			t.Errorf("cube %d: fingerprint %d, app has %d", k+1, got, want)
		}
	}
}

// speedTaps solves a day's cubes at a human pace, with bumps taps on a blocked arrow first. Returns the last tap's ms.
func speedTaps(day, bumps int, pace int64) (cubes [][][2]int64, last int64) {
	at := int64(0)
	for k := range speedCubes {
		p := generate(speedSpec(day, k))
		moves := [][2]int64{}
		if k == 0 {
			occ, gone := occupancy(p), make([]bool, len(p.paths))
			for range bumps {
				if p.free(0, occ, gone) {
					panic("the pink arrow starts free")
				}
				at += human(len(moves)) * pace
				moves = append(moves, [2]int64{0, at})
			}
		}
		for i, m := range playOut(p, false) {
			at += human(i) * pace
			moves = append(moves, [2]int64{m[0], at})
		}
		cubes = append(cubes, moves)
	}
	return cubes, at
}

func (h *harness) speedrun(tok string, day int, cubes any, wall int64) map[string]any {
	h.t.Helper()
	code, st := h.call("POST", "/v1/runs", tok, map[string]any{"mode": "speedrun", "day": day, "difficulty": "Zen", "app": 41})
	if code != 200 {
		h.t.Fatalf("start: %d %v", code, st)
	}
	h.now = h.now.Add(time.Duration(wall) * time.Millisecond)
	code, fin := h.call("POST", "/v1/runs/"+st["run"].(string)+"/finish", tok, map[string]any{"cubes": cubes})
	fin["code"] = code
	return fin
}

func TestSpeedrunBoard(t *testing.T) {
	h := newHarness(t)
	day := int(h.now.Unix() / 86400)
	tok := map[string]string{}
	for _, n := range []string{"Ada", "Bob", "Cleo"} {
		_, reg := h.call("POST", "/v1/register", "", map[string]string{"name": n})
		tok[n] = reg["token"].(string)
	}
	num := func(v any) int64 { f, _ := v.(float64); return int64(f) }
	players := func() []any {
		_, b := h.call("GET", "/v1/speedrun/"+strconv.Itoa(day), "", nil)
		return b["players"].([]any)
	}

	clean, last := speedTaps(day, 0, 1)
	bumped, lastB := speedTaps(day, 2, 1)
	slow, lastS := speedTaps(day, 0, 2)

	if f := h.speedrun(tok["Ada"], day, bumped, lastB+4000); f["status"] != "accepted" || num(f["ms"]) != lastB+2*speedBumpMs || num(f["rank"]) != 1 {
		t.Fatalf("two bumps cost ten seconds: %v, last tap %d", f, lastB)
	}
	if f := h.speedrun(tok["Bob"], day, slow, lastS+4000); f["status"] != "accepted" || num(f["rank"]) != 2 {
		t.Fatalf("slower is second: %v", f)
	}
	// The same taps from someone else are held, off the board, until an admin approves them.
	if f := h.speedrun(tok["Cleo"], day, bumped, lastB+4000); f["status"] != "review" {
		t.Fatalf("a copied run: %v", f)
	}
	// A clock that ran slow: open a minute longer than its taps say.
	if f := h.speedrun(tok["Bob"], day, clean, last+60_000); f["status"] != "review" {
		t.Fatalf("a slow clock: %v", f)
	}
	if n := len(players()); n != 2 {
		t.Fatalf("held runs are on the board: %d players", n)
	}
	h.app.store.mu.Lock()
	held := h.app.store.db.Held
	id := held[len(held)-1].Score.RunID
	xp := h.app.store.db.Devices[held[len(held)-1].Score.Device].XP
	h.app.store.mu.Unlock()
	if code, _ := h.call("POST", "/v1/admin/held/"+id, h.app.adminToken, map[string]string{"action": "approve"}); code != 200 {
		t.Fatal("approve:", code)
	}
	p := players()
	if first := p[0].(map[string]any); first["name"] != "Bob" || num(first["ms"]) != last {
		t.Fatalf("approved, Bob leads: %v", p)
	}
	h.app.store.mu.Lock()
	d := h.app.store.db.Devices[h.app.store.speedTimes(day)[0].Device]
	if d.XP <= xp || len(h.app.store.db.Scores) != 0 {
		t.Errorf("XP %d → %d, %d runs on the score board", xp, d.XP, len(h.app.store.db.Scores))
	}
	h.app.store.mu.Unlock()
	// A slower run later doesn't take the best away.
	if f := h.speedrun(tok["Bob"], day, slow, lastS+4000); num(f["rank"]) != 1 {
		t.Errorf("slower second run: %v", f)
	}
	h.app.store.mu.Lock()
	d.Banned = true
	h.app.store.mu.Unlock()
	if p = players(); len(p) != 1 || p[0].(map[string]any)["name"] != "Ada" {
		t.Errorf("banned player still there: %v", p)
	}
	h.now = h.now.Add((speedKeep + 2) * 24 * time.Hour)
	if !h.app.store.pruneSpeed(h.now) || len(players()) != 0 {
		t.Error("old times are kept")
	}
}

func TestForgedSpeedruns(t *testing.T) {
	h := newHarness(t)
	day := int(h.now.Unix() / 86400)
	_, reg := h.call("POST", "/v1/register", "", map[string]string{"name": "Mallory"})
	tok := reg["token"].(string)
	for name, mess := range map[string]func(c [][][2]int64) any{
		"two cubes":     func(c [][][2]int64) any { return c[:2] },
		"four cubes":    func(c [][][2]int64) any { return append(c, c[2]) },
		"none":          func(c [][][2]int64) any { return nil },
		"cube repeated": func(c [][][2]int64) any { return [][][2]int64{c[0], c[0], c[2]} },
		"clock restarts": func(c [][][2]int64) any {
			for i := range c[1] {
				c[1][i][1] -= c[1][0][1]
			}
			return c
		},
		"pink first": func(c [][][2]int64) any { c[0] = c[0][len(c[0])-1:]; return c },
		"take-back":  func(c [][][2]int64) any { c[0][1][0] = undoTap; return c },
		"scan":       func(c [][][2]int64) any { c[0][1][0] = puScan; return c },
	} {
		h.now = h.now.Add(time.Minute) // the rate limits
		cubes, last := speedTaps(day, 0, 1)
		if f := h.speedrun(tok, day, mess(cubes), last+4000); f["code"] != 422 {
			t.Errorf("%s: %v", name, f)
		}
	}
	for name, b := range map[string]map[string]any{
		"last week": {"mode": "speedrun", "day": day - 7, "difficulty": "Zen"},
		"easy":      {"mode": "speedrun", "day": day, "difficulty": "Easy"},
		"all":       {"mode": "speedrun", "day": day, "difficulty": "Zen", "goal": "all"},
	} {
		if code, _ := h.call("POST", "/v1/runs", tok, b); code != 400 {
			t.Errorf("%s: started with %d", name, code)
		}
	}
	if n := len(h.app.store.db.Speed); n != 0 {
		t.Errorf("%d forged times", n)
	}
}
