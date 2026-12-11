package main

import "testing"

func TestTesterSignup(t *testing.T) {
	h := newHarness(t)
	adm := "admin-token-for-tests-123456"
	if st, out := h.call("POST", "/v1/testers", "", map[string]any{"email": " Ana@Example.com "}); st != 200 || out["count"] != 1.0 {
		t.Fatalf("signup: %d %v", st, out)
	}
	if st, out := h.call("POST", "/v1/testers", "", map[string]any{"email": "ana@example.com"}); st != 200 || out["count"] != 1.0 {
		t.Fatalf("duplicate signup: %d %v", st, out)
	}
	for _, bad := range []string{"", "nope", "a@b", "Ana <ana@example.com>", "a@example.com, b@example.com"} {
		h.app.limits = newLimiter()
		if st, _ := h.call("POST", "/v1/testers", "", map[string]any{"email": bad}); st != 400 {
			t.Errorf("bad email %q accepted: %d", bad, st)
		}
	}
	if st, out := h.call("GET", "/v1/testers", "", nil); st != 200 || out["count"] != 1.0 || out["email"] != nil {
		t.Fatalf("public count: %d %v", st, out)
	}
	if st, _ := h.callList("GET", "/v1/admin/testers", "wrong"); st == 200 {
		t.Fatal("testers readable without the admin token")
	}
	st, list := h.callList("GET", "/v1/admin/testers", adm)
	if st != 200 || len(list) != 1 || list[0]["email"] != "ana@example.com" {
		t.Fatalf("admin testers: %d %v", st, list)
	}
	if st, _ := h.call("DELETE", "/v1/admin/testers/ana@example.com", adm, nil); st != 200 {
		t.Fatalf("drop tester: %d", st)
	}
	if _, list := h.callList("GET", "/v1/admin/testers", adm); len(list) != 0 {
		t.Errorf("tester still listed: %v", list)
	}
}
