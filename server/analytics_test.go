package main

import (
	"encoding/json"
	"strings"
	"testing"
	"time"
)

func (h *harness) analytics(t *testing.T) map[string]any {
	code, out := h.call("GET", "/v1/admin/analytics?days=7", h.app.adminToken, nil)
	if code != 200 {
		t.Fatalf("analytics: %d %v", code, out)
	}
	return out
}

func num(v any) int { f, _ := v.(float64); return int(f) }

func TestAnalyticsCountsRunsWithoutNamingAnyone(t *testing.T) {
	h := newHarness(t)
	_, regA := h.call("POST", "/v1/register", "", map[string]string{"name": "Ada"})
	_, regB := h.call("POST", "/v1/register", "", map[string]string{"name": "Bo"})
	a, b := regA["token"].(string), regB["token"].(string)

	if code, _ := h.call("GET", "/v1/admin/analytics", a, nil); code != 401 {
		t.Fatalf("a player read the analytics: %d", code)
	}
	// The stats token reads these totals and opens nothing else of the admin API.
	if code, _ := h.call("GET", "/v1/admin/analytics", h.app.statsToken, nil); code != 200 {
		t.Fatalf("the stats token was refused: %d", code)
	}
	for _, path := range []string{"/v1/admin/stats", "/v1/admin/devices", "/v1/admin/held", "/v1/admin/testers"} { // four: a fifth refusal is rate limited
		if code, _ := h.call("GET", path, h.app.statsToken, nil); code != 401 {
			t.Fatalf("the stats token opened %s: %d", path, code)
		}
	}

	// Ada, on the new app, wins level 1 and leaves level 2. Bo, on an old app, tries level 1 twice.
	_, st := h.call("POST", "/v1/runs", a, map[string]any{"mode": "campaign", "level": 1, "difficulty": "Easy", "app": 33})
	moves := solve(generate(specForLevel(1)), human)
	h.now = h.now.Add(time.Duration(moves[len(moves)-1][1]+800) * time.Millisecond)
	if code, fin := h.call("POST", "/v1/runs/"+st["run"].(string)+"/finish", a, map[string]any{"moves": moves}); code != 200 || fin["status"] != "accepted" {
		t.Fatalf("finish: %d %v", code, fin)
	}
	h.call("POST", "/v1/runs", a, map[string]any{"mode": "campaign", "level": 2, "difficulty": "Easy", "app": 33})
	for i := 0; i < 2; i++ {
		if code, _ := h.call("POST", "/v1/runs", b, map[string]any{"mode": "campaign", "level": 1, "difficulty": "Normal"}); code != 200 {
			t.Fatalf("an old app's start was refused: %d", code)
		}
	}

	out := h.analytics(t)
	days := out["byDay"].([]any)
	today := days[len(days)-1].(map[string]any)
	for k, want := range map[string]int{"signups": 2, "active": 2, "fresh": 2, "firstWins": 1, "starts": 4, "wins": 1} {
		if num(today[k]) != want {
			t.Errorf("today's %s = %v, want %d", k, today[k], want)
		}
	}
	levels := out["levels"].(map[string]any)
	l1 := levels["all"].([]any)[0].(map[string]any)
	if num(l1["level"]) != 1 || num(l1["starts"]) != 3 || num(l1["wins"]) != 1 {
		t.Errorf("level 1 = %v, want 3 starts and 1 win", l1)
	}
	if n := levels["33"].([]any)[0].(map[string]any); num(n["starts"]) != 1 || num(n["wins"]) != 1 {
		t.Errorf("level 1 on build 33 = %v", n)
	}
	if o := levels["old"].([]any)[0].(map[string]any); num(o["starts"]) != 2 || num(o["wins"]) != 0 {
		t.Errorf("level 1 on old apps = %v", o)
	}
	if m := out["modes"].([]any)[0].(map[string]any); m["name"] != "campaign" || num(m["starts"]) != 4 || num(m["wins"]) != 1 {
		t.Errorf("modes = %v", out["modes"])
	}
	if num(out["registered"]) != 2 || num(out["atLeast"].([]any)[0]) != 1 || num(out["wonToday"]) != 1 {
		t.Errorf("registered %v, with a run %v, won today %v", out["registered"], out["atLeast"], out["wonToday"])
	}

	// What's stored is counts and nothing else: no id, token hash, friend code or name of either player.
	h.app.store.mu.Lock()
	raw, _ := json.Marshal(h.app.store.db.Stats)
	var marks []string
	for id, d := range h.app.store.db.Devices {
		marks = append(marks, id, d.TokenHash, d.Code, d.Name)
	}
	h.app.store.mu.Unlock()
	for _, m := range marks {
		if m != "" && strings.Contains(string(raw), m) {
			t.Fatalf("the totals name a player: %q in %s", m, raw)
		}
	}

	// A restart forgets who played today, except the ones whose win says so: Ada isn't counted twice.
	h.app.store.mu.Lock()
	h.app.store.seen = nil
	h.app.store.mu.Unlock()
	h.call("POST", "/v1/runs", a, map[string]any{"mode": "campaign", "level": 2, "difficulty": "Easy", "app": 33})
	days = h.analytics(t)["byDay"].([]any)
	if got := num(days[len(days)-1].(map[string]any)["active"]); got != 2 {
		t.Errorf("active after a restart = %d, want 2", got)
	}

	// Ada comes back the next day. Once that day is over, one of the two who signed up came back on day 1.
	h.now = h.now.Add(24 * time.Hour)
	h.call("POST", "/v1/runs", a, map[string]any{"mode": "daily", "day": int(h.now.Unix() / 86400), "seed": dailySpec(int(h.now.Unix() / 86400)).Seed, "difficulty": "Easy", "app": 33})
	h.now = h.now.Add(24 * time.Hour)
	out = h.analytics(t)
	week := out["cohorts"].([]any)[0].(map[string]any)
	back := week["back"].([]any)[0].([]any)
	if num(week["size"]) != 2 || num(back[0]) != 1 || num(back[1]) != 2 {
		t.Errorf("cohort = %v, want 1 of 2 back on day 1", week)
	}
	// Day 3 hasn't come yet for them: nothing to divide by.
	if d3 := week["back"].([]any)[1].([]any); num(d3[1]) != 0 {
		t.Errorf("day 3 already has a denominator: %v", d3)
	}
}

func TestAnalyticsDropsOldDays(t *testing.T) {
	h := newHarness(t)
	_, reg := h.call("POST", "/v1/register", "", map[string]string{"name": "Ada"})
	tok := reg["token"].(string)
	h.call("POST", "/v1/runs", tok, map[string]any{"mode": "campaign", "level": 99, "difficulty": "Normal", "app": 33})
	first := int(h.now.Unix() / 86400)
	h.now = h.now.Add(statDays * 24 * time.Hour)
	h.call("POST", "/v1/runs", tok, map[string]any{"mode": "campaign", "level": 1, "difficulty": "Normal", "app": 33})
	h.app.store.mu.Lock()
	defer h.app.store.mu.Unlock()
	st := h.app.store.db.Stats
	if st[first] != nil || len(st) != 1 {
		t.Fatalf("old days kept: %d days", len(st))
	}
	// A player who signed up longer ago than is counted day by day lands in the last slot, like a level past the cap.
	if ds := st[first+statDays]; ds.Ages[statAges] != 1 || ds.Levels["33"][0][0] != 1 {
		t.Fatalf("today = %+v", ds)
	}
}
