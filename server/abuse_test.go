package main

import (
	"encoding/json"
	"fmt"
	"os"
	"slices"
	"strings"
	"testing"
	"testing/synctest"
	"time"
)

// What one player, or a few throwaway sign-ups, can do to everyone else's data.

// seasoned makes a new player one whose reports count: a verified run, and past reporterAge.
func (h *harness) seasoned(code string) {
	s := h.app.store
	s.mu.Lock()
	defer s.mu.Unlock()
	d := s.db.Devices[s.byCode(code)]
	d.Runs, d.Created = 1, h.now.Add(-reporterAge).Unix()
}

func devOf(tok string) string { return strings.SplitN(tok, ".", 2)[0] }

func (h *harness) send(tok string, body map[string]any, moves [][2]int64, took time.Duration) map[string]any {
	h.t.Helper()
	h.app.limits = newLimiter()
	_, st := h.call("POST", "/v1/runs", tok, body)
	h.now = h.now.Add(took)
	code, out := h.call("POST", "/v1/runs/"+st["run"].(string)+"/finish", tok, map[string]any{"moves": moves})
	if code != 200 {
		h.t.Fatalf("finish: %d %v", code, out)
	}
	return out
}

func isDirty(s *Store) bool {
	select {
	case <-s.dirty:
		return true
	default:
		return false
	}
}

func TestHeldRunsAreCappedPerPlayer(t *testing.T) {
	st, _ := openStore(t.TempDir() + "/db.json")
	hold := func(dev, run string) { st.hold(Held{Score: Score{Device: dev, RunID: run}}) }
	count := func(dev string) (n int, first string) {
		for _, h := range st.db.Held {
			if h.Score.Device == dev {
				if n++; n == 1 {
					first = h.Score.RunID
				}
			}
		}
		return
	}
	hold("honest", "h0")
	for i := 0; i < heldPerDevice+3; i++ {
		hold("busy", fmt.Sprint("b", i))
	}
	if n, first := count("busy"); n != heldPerDevice || first != "b3" {
		t.Fatalf("busy player holds %d runs from %s, want the newest %d", n, first, heldPerDevice)
	}
	// A full list makes room by taking from whoever has the most in it, never from a player with one run.
	for i := 0; len(st.db.Held) < maxHeld; i++ {
		hold(fmt.Sprint("p", i), "x")
	}
	hold("late", "l0")
	if n, _ := count("busy"); n != heldPerDevice-1 || len(st.db.Held) != maxHeld {
		t.Fatalf("full list: busy has %d, %d in all", n, len(st.db.Held))
	}
	for _, dev := range []string{"honest", "late"} {
		if n, _ := count(dev); n != 1 {
			t.Fatalf("%s's held run is gone", dev)
		}
	}
}

func TestHeldRunsGoWithABanAndStayOutOfTheTotals(t *testing.T) {
	h := newHarness(t)
	bot, _ := h.player("Bot")
	cube := map[string]any{"mode": "free", "n": 6, "maxLen": 6, "seed": 42, "difficulty": "Easy", "app": 33}
	moves := solve(generate(LevelSpec{N: 6, MaxLen: 6, Seed: 42}), func(int) int64 { return 40 })
	if out := h.send(bot, cube, moves, 10*time.Second); out["status"] != "review" {
		t.Fatalf("bot run not held: %v", out)
	}
	if m := h.app.store.db.Stats[int(h.now.Unix()/86400)].Modes["free"]; m[0] != 1 || m[1] != 0 {
		t.Fatalf("a held run counted as won: %v", *m)
	}
	h.call("POST", "/v1/admin/devices/"+devOf(bot), h.app.adminToken, map[string]any{"banned": true})
	if n := len(h.app.store.db.Held); n != 0 {
		t.Fatalf("%d held runs left after the ban", n)
	}
}

// A clock that claims more time than the server saw pass doesn't get into the day's totals.
func TestTotalsUseTheServersClock(t *testing.T) {
	h := newHarness(t)
	ann, _ := h.player("Ann")
	moves := solve(generate(LevelSpec{N: 6, MaxLen: 6, Seed: 42}), human)
	last := moves[len(moves)-1][1]
	moves[len(moves)-1][1] = last + 25_000 // still inside clockSlackMs, so the run is accepted
	out := h.send(ann, map[string]any{"mode": "free", "n": 6, "maxLen": 6, "seed": 42, "difficulty": "Zen"}, moves, time.Duration(last+1000)*time.Millisecond)
	if out["status"] != "accepted" {
		t.Fatal(out)
	}
	if got, most := h.app.store.db.Stats[int(h.now.Unix()/86400)].Modes["free"][3], int(last+1000)/1000; got > most {
		t.Fatalf("counted %ds for a run the server saw open for %ds", got, most)
	}
}

func TestAppBuildsPerDayAreBounded(t *testing.T) {
	st, _ := openStore(t.TempDir() + "/db.json")
	now := time.Unix(1_800_000_000, 0)
	run := func(build int) *Run { return &Run{Mode: "campaign", Diff: "Easy", Level: 1, App: appKey(build)} }
	for b := 1; b <= 500; b++ {
		st.countStart("d", &Device{}, run(b), now)
	}
	st.countStart("d", &Device{}, run(0), now)
	st.countWin(run(1), 0, 0, false, now)
	st.countWin(run(400), 0, 0, false, now)
	ds, _ := st.statsFor(now)
	if len(ds.Apps) != statApps+2 || len(ds.Levels) != statApps+2 { // and "other" and "old"
		t.Fatalf("%d app names, %d level tables", len(ds.Apps), len(ds.Levels))
	}
	if o := ds.Apps[otherApp]; o[0] != 500-statApps || o[1] != 1 || ds.Apps["1"][1] != 1 || ds.Apps["old"][0] != 1 {
		t.Fatalf("other %v, build 1 %v, old %v", o, ds.Apps["1"], ds.Apps["old"])
	}
}

// A player's many runs all stay on the list, but only those someone can open, and a few more, keep their taps.
func TestTapsAreKeptForFewOfAPlayersRuns(t *testing.T) {
	st, _ := openStore(t.TempDir() + "/db.json")
	st.db.Devices["busy"] = &Device{Name: "Busy"}
	st.addScore(Score{RunID: "daily", Device: "busy", Score: 1, Day: 20_000, Moves: [][2]int64{{1, 2}, {0, 3}}})
	const runs = 100
	for i := 0; i < runs; i++ {
		st.addScore(Score{RunID: fmt.Sprint("r", i), Device: "busy", Score: 100 + i, Spec: LevelSpec{N: 5, Seed: int64(i)}, Moves: [][2]int64{{1, int64(i)}, {0, 900}}})
	}
	with := 0
	for _, sc := range st.db.Scores {
		if sc.Moves != nil {
			with++
		}
	}
	if len(st.db.Scores) != runs+1 || with != 5+1+movesPerRest {
		t.Fatalf("%d runs, %d with taps", len(st.db.Scores), with)
	}
	if st.replayOf("daily") == nil || st.replayOf(fmt.Sprint("r", runs-1)) == nil || st.replayOf("r0") != nil {
		t.Fatal("the wrong runs lost their taps")
	}
	// A copy of a run that lost its taps is still known for one.
	if of := st.copyOf("thief", LevelSpec{N: 5, Seed: 0}, [][2]int64{{1, 0}, {0, 900}}); of != "r0" {
		t.Fatalf("copy of a thinned run: %q", of)
	}
}

func TestCopiedReplayIsHeld(t *testing.T) {
	h := newHarness(t)
	ann, _ := h.player("Ann")
	eve, _ := h.player("Eve")
	cube := map[string]any{"mode": "free", "n": 6, "maxLen": 6, "seed": 42, "difficulty": "Easy"}
	moves := solve(generate(LevelSpec{N: 6, MaxLen: 6, Seed: 42}), human)
	took := time.Duration(moves[len(moves)-1][1]+800) * time.Millisecond
	if out := h.send(ann, cube, moves, took); out["status"] != "accepted" {
		t.Fatal(out)
	}
	if out := h.send(eve, cube, moves, took); out["status"] != "review" {
		t.Fatalf("Eve sent in Ann's run: %v", out)
	}
	if why := h.app.store.db.Held[0].Reasons; len(why) != 1 || !strings.Contains(why[0], h.app.store.db.Scores[0].RunID) {
		t.Fatalf("reasons: %v", why)
	}
	// The same solution at her own pace is hers, and Ann may repeat herself.
	own := slices.Clone(moves)
	own[1][1]++
	for tok, m := range map[string][][2]int64{eve: own, ann: moves} {
		if out := h.send(tok, cube, m, took); out["status"] != "accepted" {
			t.Fatal(out)
		}
	}
}

func TestDroppingNoNoteSavesNothing(t *testing.T) {
	h := newHarness(t)
	ann, _ := h.player("Ann")
	d := h.app.store.db.Devices[devOf(ann)]
	d.Inbox = []Note{{ID: "n1"}}
	isDirty(h.app.store) // from signing up
	if st, _ := h.call("DELETE", "/v1/me/inbox/nope", ann, nil); st != 200 || isDirty(h.app.store) {
		t.Fatalf("an unknown note: %d, or it queued a save", st)
	}
	if st, _ := h.call("DELETE", "/v1/me/inbox/n1", ann, nil); st != 200 || !isDirty(h.app.store) || len(d.Inbox) != 0 {
		t.Fatalf("a real note: %d, %v", st, d.Inbox)
	}
}

func TestSaverSpacesSaves(t *testing.T) {
	file := t.TempDir() + "/db.json"
	synctest.Test(t, func(t *testing.T) { // on a fake clock
		st, _ := openStore(file)
		go st.saver()
		saved := func() int {
			raw, _ := os.ReadFile(file)
			var db DB
			json.Unmarshal(raw, &db)
			return len(db.Devices)
		}
		add := func(id string) {
			st.mu.Lock()
			st.db.Devices[id] = &Device{}
			st.mu.Unlock()
			st.markDirty()
		}
		after := func(d time.Duration) int { time.Sleep(d); synctest.Wait(); return saved() }
		add("a")
		if n := after(400 * time.Millisecond); n != 1 {
			t.Fatalf("the first change isn't on disk after 0.4s (%d)", n)
		}
		add("b")
		if n := after(time.Second); n != 1 {
			t.Fatalf("saved again within saveEvery (%d)", n)
		}
		add("c")
		if n := after(saveEvery); n != 3 {
			t.Fatalf("%d of 3 on disk after saveEvery", n)
		}
		// Shutdown saves by itself, whatever the saver is waiting for.
		add("d")
		if err := st.save(); err != nil || saved() != 4 {
			t.Fatalf("final save: %v, %d of 4", err, saved())
		}
		close(st.dirty)
		after(2 * saveEvery) // the saver finishes what was queued, then ends
	})
}

func TestPublishingIsCountedPerDay(t *testing.T) {
	h := newHarness(t)
	ann, code := h.player("Ann")
	h.earn(code, 100)
	publish := func(seed int) (int, map[string]any) {
		return h.call("POST", "/v1/cubes", ann, map[string]any{"title": "Cube", "n": 5, "maxLen": 4, "seed": seed})
	}
	for i := 0; i < cubesPerDay; i++ {
		st, out := publish(i)
		if st != 200 {
			t.Fatalf("cube %d: %d %v", i, st, out)
		}
		if st, _ := h.call("DELETE", "/v1/cubes/"+out["id"].(string), ann, nil); st != 200 {
			t.Fatalf("remove: %d", st)
		}
	}
	if st, _ := publish(99); st != 429 {
		t.Fatalf("removing cubes gave the day's places back: %d", st)
	}
	// It's saved with the player, so a restart doesn't forget it; a day later there's room again.
	h.app.store.save()
	again, _ := openStore(h.app.store.file)
	if n := len(again.db.Devices[devOf(ann)].Published); n != cubesPerDay {
		t.Fatalf("%d publishes saved", n)
	}
	h.now = h.now.Add(24 * time.Hour)
	h.app.limits = newLimiter()
	if st, _ := publish(99); st != 200 {
		t.Fatalf("the next day: %d", st)
	}
	// Tries are limited too, before anything is built.
	h.app.limits = newLimiter()
	last := 0
	for i := 0; i < 11; i++ {
		last, _ = publish(99)
	}
	if last != 429 {
		t.Fatalf("eleventh try in a row: %d", last)
	}
}

func TestReportsFromThrowawaysDontCount(t *testing.T) {
	h := newHarness(t)
	ann, annCode := h.player("Ann")
	h.call("POST", "/v1/me/bio", ann, map[string]string{"bio": "I love cubes"})
	h.app.store.db.Cubes = map[string]*CommunityCube{"abcd0123": {ID: "abcd0123", Title: "Fine", Author: devOf(ann)}}
	report := func(tok string) {
		h.t.Helper()
		if st, out := h.call("POST", "/v1/cubes/abcd0123/report", tok, nil); st != 200 || out["id"] != "abcd0123" {
			t.Fatalf("cube report: %d %v", st, out)
		}
		if st, out := h.call("POST", "/v1/report/"+annCode, tok, nil); st != 200 || out["ok"] != true {
			t.Fatalf("bio report: %d %v", st, out)
		}
	}
	counted := func() (int, int) {
		return len(h.app.store.db.Cubes["abcd0123"].Reporters), len(h.app.store.db.Reports)
	}
	fresh, _ := h.player("Fresh") // just signed up
	report(fresh)
	idle, idleCode := h.player("Idle") // here for a while, never finished a run
	h.seasoned(idleCode)
	h.app.store.db.Devices[devOf(idle)].Runs = 0
	report(idle)
	quick, quickCode := h.player("Quick") // a run, but signed up just now
	h.seasoned(quickCode)
	h.app.store.db.Devices[devOf(quick)].Created = h.now.Unix()
	report(quick)
	if c, b := counted(); c != 0 || b != 0 {
		t.Fatalf("throwaway reports counted: %d on the cube, %d on the bio", c, b)
	}
	bob, bobCode := h.player("Bob")
	h.seasoned(bobCode)
	report(bob)
	if c, b := counted(); c != 1 || b != 1 {
		t.Fatalf("a player's reports: %d on the cube, %d on the bio", c, b)
	}
	last := 0
	for i := 0; i < 10; i++ {
		last, _ = h.call("POST", "/v1/cubes/abcd0123/report", bob, nil)
	}
	if last != 429 {
		t.Fatalf("eleventh cube report in a row: %d", last)
	}
}

func TestFriendsLookup(t *testing.T) {
	h := newHarness(t)
	ann, annCode := h.player("Ann")
	h.call("POST", "/v1/me/bio", ann, map[string]string{"bio": "I love cubes"})
	look := func(codes string) (int, []any) {
		st, out := h.call("GET", "/v1/friends?codes="+codes, "", nil)
		f, _ := out["friends"].([]any)
		return st, f
	}
	if st, f := look(annCode); st != 200 || len(f) != 1 || f[0].(map[string]any)["name"] != "Ann" || f[0].(map[string]any)["bio"] != nil {
		t.Fatalf("a private player: %d %v", st, f)
	}
	h.call("POST", "/v1/me/profile", ann, map[string]any{"public": true})
	if _, f := look(annCode); f[0].(map[string]any)["bio"] != "I love cubes" {
		t.Fatalf("a public player's bio: %v", f)
	}
	// Trying codes nobody has runs out; asking for real friends doesn't.
	for i := 0; i < 60; i++ {
		if st, _ := look(annCode); st != 200 {
			t.Fatalf("friends list refused after %d: %d", i, st)
		}
	}
	guesses := make([]string, 50)
	for i := range guesses {
		guesses[i] = fmt.Sprintf("0000%04X", i)
	}
	n := 0
	for ; n < 20; n++ {
		if st, _ := look(strings.Join(guesses, ",")); st == 429 {
			break
		}
	}
	if n != 6 {
		t.Fatalf("%d pages of made-up codes answered, want 6", n)
	}
}

func TestJunkCrashesDontPushOutRealOnes(t *testing.T) {
	h := newHarness(t)
	report := func(trace string) int {
		st, _ := h.call("POST", "/v1/crash", "", map[string]any{"version": "1", "trace": trace})
		return st
	}
	for i := 0; i < 3; i++ {
		report("real")
	}
	taken := 0
	for i := 0; i < maxCrashes*2; i++ {
		if i%50 == 0 {
			h.now = h.now.Add(24 * time.Hour)
		}
		h.app.limits = newLimiter()
		if report(fmt.Sprint("junk ", i)) == 200 {
			taken++
		}
	}
	if taken != 8*newCrashes {
		t.Fatalf("%d new crashes taken in 8 days, want %d", taken, 8*newCrashes)
	}
	s := h.app.store
	if i := slices.IndexFunc(s.db.Crashes, func(c Crash) bool { return c.Trace == "real" }); i < 0 || s.db.Crashes[i].Count != 3 || len(s.db.Crashes) != maxCrashes {
		t.Fatalf("the real crash is gone, or %d kept", len(s.db.Crashes))
	}
	// A known crash still counts once the day's new ones are used up, also after a restart.
	s.crashDay = 0
	h.app.limits = newLimiter()
	if st := report("one more"); st != 429 {
		t.Fatalf("a new crash past the day's limit: %d", st)
	}
	if st := report("real"); st != 200 {
		t.Fatalf("a known crash: %d", st)
	}
	// One address alone doesn't get to use up the day.
	h.now = h.now.Add(24 * time.Hour)
	h.app.limits = newLimiter()
	got := 0
	for i := 0; i < 20; i++ {
		delete(h.app.limits.b, "crash:127.0.0.1")
		if report(fmt.Sprint("more ", i)) == 200 {
			got++
		}
	}
	if got != 10 {
		t.Fatalf("one address added %d new crashes, want 10", got)
	}
}

func TestCubeIDsAreFresh(t *testing.T) {
	st, _ := openStore(t.TempDir() + "/db.json")
	st.db.Cubes = map[string]*CommunityCube{}
	for i := 0; i < 1000; i++ {
		id := st.newCubeID()
		if len(id) != 8 || strings.Trim(id, "0123456789abcdef") != "" || st.db.Cubes[id] != nil {
			t.Fatalf("cube id %q", id)
		}
		st.db.Cubes[id] = &CommunityCube{ID: id}
	}
}
