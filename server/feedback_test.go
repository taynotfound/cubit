package main

import (
	"fmt"
	"strings"
	"testing"
	"time"
)

func message(text string) map[string]any {
	return map[string]any{"kind": "idea", "text": text, "contact": "me@example.org", "version": "1.13.0", "android": 36, "model": "Pixel 9", "lang": "de"}
}

func TestFeedback(t *testing.T) {
	h := newHarness(t)
	if st, out := h.call("POST", "/v1/feedback", "", message("  More\x00 packs\nplease ")); st != 200 {
		t.Fatalf("feedback: %d %v", st, out)
	}
	for name, change := range map[string]func(map[string]any){
		"empty text": func(m map[string]any) { m["text"] = " \n " }, "kind": func(m map[string]any) { m["kind"] = "spam" },
		"version": func(m map[string]any) { m["version"] = "<b>" }, "a token": func(m map[string]any) { m["token"] = "abc" },
	} {
		m := message("x")
		change(m)
		if st, _ := h.call("POST", "/v1/feedback", "", m); st != 400 {
			t.Errorf("bad %s: %d", name, st)
		}
	}
	for _, tok := range []string{"", "wrong", "stats-token-for-tests-123456"} {
		if st, _ := h.call("GET", "/v1/admin/feedback", tok, nil); st == 200 {
			t.Fatalf("feedback readable with token %q", tok)
		}
	}
	_, out := h.call("GET", "/v1/admin/feedback", testAdmin, nil)
	list := out["feedback"].([]any)
	if len(list) != 1 || list[0].(map[string]any)["text"] != "More packs\nplease" {
		t.Fatalf("admin feedback: %v", out)
	}
	if st, _ := h.call("DELETE", "/v1/admin/feedback/"+list[0].(map[string]any)["id"].(string), testAdmin, nil); st != 200 || len(h.app.store.db.Voices.Feedback) != 0 {
		t.Fatalf("delete: %d", st)
	}
}

func TestFeedbackIsCappedAndForgotten(t *testing.T) {
	h := newHarness(t)
	post := func() int {
		st, _ := h.call("POST", "/v1/feedback", "", message(strings.Repeat("ü", 1500)))
		return st
	}
	took := 0
	for i := 0; i < 8; i++ {
		if post() == 200 {
			took++
		}
	}
	if took != 5 {
		t.Errorf("one address sent %d in a row, want 5", took)
	}
	if n := len([]rune(h.app.store.db.Voices.Feedback[0].Text)); n != maxFeedbackText {
		t.Errorf("kept %d characters", n)
	}
	for i := took; i < newFeedback; i++ {
		h.app.limits = newLimiter()
		if st := post(); st != 200 {
			t.Fatalf("message %d: %d", i, st)
		}
	}
	h.app.limits = newLimiter()
	if st := post(); st != 429 {
		t.Errorf("past the day's limit: %d", st)
	}
	h.now = h.now.Add(24 * time.Hour)
	if st := post(); st != 200 {
		t.Errorf("the next day: %d", st)
	}
	if h.app.store.pruneFeedback(h.now.Add(feedbackKeep - 12*time.Hour)); len(h.app.store.db.Voices.Feedback) != 1 {
		t.Errorf("%d left after a year, want the last day's", len(h.app.store.db.Voices.Feedback))
	}
}

func TestMoodsAndLevelVotesAreOnlyCounted(t *testing.T) {
	h := newHarness(t)
	for i := 0; i < maxMoodApps+3; i++ {
		h.app.limits = newLimiter()
		if st, _ := h.call("POST", "/v1/mood", "", map[string]any{"mood": 1, "version": fmt.Sprintf("1.13.%d", i)}); st != 200 {
			t.Fatalf("mood: %d", st)
		}
	}
	if v := h.app.store.db.Voices; len(v.Moods) != maxMoodApps+1 || v.Moods["other"][0] != 3 {
		t.Errorf("made-up versions: %d kept", len(v.Moods))
	}
	for _, won := range []bool{true, false, false} {
		if st, _ := h.call("POST", "/v1/levelvote", "", map[string]any{"level": 2, "vote": 3, "won": won}); st != 200 {
			t.Fatalf("level vote: %d", st)
		}
	}
	if l := h.app.store.db.Voices.Levels[2]; l[0][2] != 2 || l[1][2] != 1 {
		t.Errorf("level votes: %v", l)
	}
	for _, b := range []map[string]any{{"level": 13, "vote": 1}, {"level": 0, "vote": 1}, {"level": 1, "vote": 4}} {
		if st, _ := h.call("POST", "/v1/levelvote", "", b); st != 400 {
			t.Errorf("%v: %d", b, st)
		}
	}
	if st, _ := h.call("POST", "/v1/mood", "", map[string]any{"mood": 0, "version": "1.13.0"}); st != 400 {
		t.Errorf("mood 0: %d", st)
	}
}

func TestPollAndSupport(t *testing.T) {
	h := newHarness(t)
	if _, out := h.call("GET", "/v1/news", "", nil); out["poll"] != nil {
		t.Fatalf("a poll before there is one: %v", out)
	}
	open := func(q string, opts ...string) int {
		st, _ := h.call("POST", "/v1/admin/poll", testAdmin, map[string]any{"question": q, "options": opts})
		return st
	}
	if open("One?", "only", " ") != 400 || open("What next?", "Packs", "Themes", "Modes") != 200 {
		t.Fatal("opening a poll")
	}
	_, out := h.call("GET", "/v1/news", "", nil)
	p := out["poll"].(map[string]any)
	if p["question"] != "What next?" || p["votes"] != nil {
		t.Fatalf("news: %v", out)
	}
	vote := func(c int) int {
		h.app.limits = newLimiter()
		st, _ := h.call("POST", "/v1/poll", "", map[string]any{"poll": p["id"], "choice": c})
		return st
	}
	if vote(1) != 200 || vote(3) != 400 || vote(-1) != 400 || h.app.store.db.Voices.Polls[0].Votes[1] != 1 {
		t.Errorf("votes: %v", h.app.store.db.Voices.Polls)
	}
	if open("") != 200 || vote(1) != 404 {
		t.Error("an ended poll still takes votes")
	}
	if st, _ := h.call("POST", "/v1/admin/support", "", map[string]any{"cost": "1 €"}); st == 200 {
		t.Error("support page editable without the token")
	}
	if st, _ := h.call("POST", "/v1/admin/support", testAdmin, map[string]any{"cost": "12 €", "coffees": 4, "supporters": []string{"Mira", " ", "Ben"}}); st != 200 {
		t.Fatalf("support: %d", st)
	}
	_, out = h.call("GET", "/v1/news", "", nil)
	s := out["support"].(map[string]any)
	if s["cost"] != "12 €" || s["coffees"] != 4.0 || len(s["supporters"].([]any)) != 2 {
		t.Errorf("support: %v", s)
	}
}

func TestHabitsAreCountedByWeek(t *testing.T) {
	h := newHarness(t)
	report := func(off, tried []string, exit string) int {
		h.app.limits = newLimiter()
		st, _ := h.call("POST", "/v1/habits", "", map[string]any{"off": off, "tried": tried, "exit": exit})
		return st
	}
	if report([]string{"story", "bosses"}, []string{"fun"}, "train") != 200 || report(nil, nil, "slide") != 200 {
		t.Fatal("a good report was refused")
	}
	for _, st := range []int{report([]string{"story", "story"}, nil, "slide"), report([]string{"nonsense"}, nil, "slide"), report(nil, []string{"x"}, "slide"), report(nil, nil, "")} {
		if st != 400 {
			t.Errorf("a bad report: %d", st)
		}
	}
	_, out := h.call("GET", "/v1/admin/feedback", testAdmin, nil)
	weeks := out["habits"].(map[string]any)
	if len(weeks) != 1 {
		t.Fatalf("weeks: %v", weeks)
	}
	for _, w := range weeks {
		w := w.(map[string]any)
		if w["phones"] != 2.0 || w["off"].(map[string]any)["story"] != 1.0 || w["exit"].(map[string]any)["slide"] != 1.0 {
			t.Errorf("week: %v", w)
		}
	}
	for i := 0; i < habitWeeks+3; i++ {
		h.now = h.now.Add(7 * 24 * time.Hour)
		report(nil, nil, "slide")
	}
	if n := len(h.app.store.db.Voices.Habits); n != habitWeeks {
		t.Errorf("%d weeks kept, want %d", n, habitWeeks)
	}
	// Only the newest are kept, also past the turn of the year.
	y, w := h.now.UTC().ISOWeek()
	if h.app.store.db.Voices.Habits[fmt.Sprintf("%d-W%02d", y, w)] == nil {
		t.Error("this week is gone")
	}
}
