package main

import (
	"testing"
	"time"
)

func TestCrashReports(t *testing.T) {
	h := newHarness(t)
	adm := "admin-token-for-tests-123456"
	report := map[string]any{"version": "1.10.3", "android": 36, "model": "Pixel 9", "trace": "java.lang.IllegalStateException: boom\n\tat com.cubit.game.MainActivity.onCreate"}
	for i := 0; i < 2; i++ {
		if st, out := h.call("POST", "/v1/crash", "", report); st != 200 {
			t.Fatalf("crash report: %d %v", st, out)
		}
	}
	if st, _ := h.call("POST", "/v1/crash", "", map[string]any{"version": "1.10.3", "trace": ""}); st != 400 {
		t.Errorf("empty trace accepted: %d", st)
	}
	if st, _ := h.call("POST", "/v1/crash", "", map[string]any{"version": "1", "trace": "x", "token": "abc"}); st != 400 {
		t.Errorf("unknown field accepted: %d", st)
	}
	if st, _ := h.callList("GET", "/v1/admin/crashes", "wrong"); st == 200 {
		t.Fatal("crashes readable without the admin token")
	}
	st, list := h.callList("GET", "/v1/admin/crashes", adm)
	if st != 200 || len(list) != 1 || list[0]["count"] != 2.0 || list[0]["model"] != "Pixel 9" {
		t.Fatalf("admin crashes: %d %v", st, list)
	}
	if st, _ := h.call("DELETE", "/v1/admin/crashes/"+list[0]["id"].(string), adm, nil); st != 200 {
		t.Fatalf("drop crash: %d", st)
	}
	if _, list := h.callList("GET", "/v1/admin/crashes", adm); len(list) != 0 {
		t.Errorf("crash still listed after delete: %v", list)
	}
}

func TestCrashListIsCapped(t *testing.T) {
	h := newHarness(t)
	for i := 0; i < maxCrashes+5; i++ {
		h.app.limits = newLimiter() // the per-IP limit isn't what this tests
		if i > 0 && i%newCrashes == 0 {
			h.now = h.now.Add(24 * time.Hour) // nor the number of new ones a day
		}
		if st, _ := h.call("POST", "/v1/crash", "", map[string]any{"version": "1", "trace": string(rune('A'+i%26)) + string(rune('a'+i/26))}); st != 200 {
			t.Fatalf("report %d: %d", i, st)
		}
	}
	if n := len(h.app.store.db.Crashes); n != maxCrashes {
		t.Errorf("kept %d crashes, want %d", n, maxCrashes)
	}
}
