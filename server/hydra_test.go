package main

import (
	"testing"
	"time"
)

// Hydra cubes, pinned against HydraTest in PuzzleTest.kt: each hydra and its tail's way out, each arrow left two-way.
func TestHydrasMatchApp(t *testing.T) {
	specs := []LevelSpec{specForLevel(1), specForLevel(4), specForLevel(20), specForLevel(30), dailySpec(20394), {N: 14, MaxLen: 20, Seed: -987654321}}
	want := []int64{8061858549886812865, -3240036490479186662, 2487668450126207194, 2552538047903785905, -5546016278310219372, -4807574751162479203}
	for i, s := range specs {
		s.Special, s.NoLocks = i > 0 && i != 4, true
		plain := generate(s)
		s.Hydra = true
		p := generate(s)
		h := uint64(14695981039346656037)
		mix := func(v int64) { h = (h ^ uint64(v)) * 1099511628211 }
		for a := range p.paths {
			if p.hydra[a] {
				mix(int64(a))
				for _, c := range p.tailExit(a) {
					mix(10_000 + int64(c))
				}
			}
			if p.twoWay[a] {
				mix(20_000 + int64(a))
			}
		}
		if got := int64(h); got != want[i] {
			t.Errorf("spec %+v: hydra print %d, app has %d", s, got, want[i])
		}
		if fingerprint(p) != fingerprint(plain) {
			t.Errorf("spec %+v: hydras changed the arrows", s)
		}
		if moves := playOut(p, false); moves[len(moves)-1][0] != 0 {
			t.Errorf("spec %+v: stuck before the pink arrow", s)
		}
	}
}

func TestHydraRunEndToEnd(t *testing.T) {
	h := newHarness(t)
	_, reg := h.call("POST", "/v1/register", "", map[string]string{"name": "Hercules"})
	tok := reg["token"].(string)
	code, st := h.call("POST", "/v1/runs", tok, map[string]any{"mode": "campaign", "level": 4, "difficulty": "Hydra", "special": true, "noLocks": true})
	if code != 200 {
		t.Fatalf("start: %d %v", code, st)
	}
	s := specForLevel(4)
	s.Special, s.NoLocks, s.Hydra = true, true, true
	p := generate(s)
	moves := playOut(p, false)
	for i := range moves { // a human pace
		moves[i][1] = human(i)
		if i > 0 {
			moves[i][1] += moves[i-1][1]
		}
	}
	h.now = h.now.Add(time.Duration(moves[len(moves)-1][1]+800) * time.Millisecond)
	code, fin := h.call("POST", "/v1/runs/"+st["run"].(string)+"/finish", tok, map[string]any{"moves": moves})
	if code != 200 || fin["status"] != "accepted" {
		t.Fatalf("finish: %d %v", code, fin)
	}
	_, board := h.call("GET", "/v1/leaderboard", "", nil)
	top := board["scores"].([]any)[0].(map[string]any)
	code, rp := h.call("GET", "/v1/runs/"+top["run"].(string)+"/replay", "", nil)
	if code != 200 || top["difficulty"] != "Hydra" || rp["hydra"] != true {
		t.Fatalf("board/replay: %v %v", top, rp)
	}

	// A hydra with a clear head and a blocked tail stays put.
	occ, gone := occupancy(p), make([]bool, len(p.paths))
	for a := range p.paths {
		if p.hydra[a] && laneClear(occ, a, p.exitOf(a)) && !laneClear(occ, a, p.tailExit(a)) {
			if p.free(a, occ, gone) {
				t.Fatalf("hydra %d left with its tail blocked", a)
			}
			return
		}
	}
	t.Fatal("no hydra with only its tail blocked to check")
}
