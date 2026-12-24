package main

import (
	"fmt"
	"net/http"
	"net/mail"
	"sort"
	"strings"
)

// Google Play testers. Google lists a new personal developer's app only after a closed test with at least 12
// testers opted in for 14 days, so the website asks for volunteers: they leave the email of their Google account,
// the admin copies the list into Play Console's email list, and sends them the opt-in link. Nothing else is
// stored with the address, and it is used for nothing else. The admin deletes it when the test is over.

const maxTesters = 1000

type Tester struct {
	Email string `json:"email"`
	At    int64  `json:"at"`
}

// POST /v1/testers {email}: from the website (CORS), so it answers like a simple request.
func (a *App) testerSignup(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Access-Control-Allow-Origin", "*")
	var in struct {
		Email string `json:"email"`
	}
	if !decode(w, r, 1<<10, &in) {
		return
	}
	email := strings.ToLower(strings.TrimSpace(in.Email))
	addr, err := mail.ParseAddress(email)
	if err != nil || addr.Address != email || len(email) > 254 || !strings.Contains(email[strings.LastIndex(email, "@"):], ".") {
		fail(w, http.StatusBadRequest, "that doesn't look like an email address")
		return
	}
	ip, _ := a.clientIP(r)
	if !a.limits.allow("tester:"+ipKey(ip), 3, 0.05) || !a.limits.allow("tester:*", 60, 10) {
		fail(w, http.StatusTooManyRequests, "slow down")
		return
	}
	a.store.mu.Lock()
	dup := false
	for _, t := range a.store.db.Testers {
		if t.Email == email {
			dup = true
		}
	}
	full := !dup && len(a.store.db.Testers) >= maxTesters
	if !dup && !full {
		a.store.db.Testers = append(a.store.db.Testers, Tester{Email: email, At: a.now().Unix()})
	}
	n := len(a.store.db.Testers)
	a.store.mu.Unlock()
	if full {
		fail(w, http.StatusServiceUnavailable, "the tester list is full, thank you!")
		return
	}
	if !dup {
		a.store.markDirty()
		a.notifyAdmin(fmt.Sprintf("New Google Play tester signed up (%d so far)", n))
	}
	send(w, http.StatusOK, map[string]any{"ok": true, "count": n})
}

// GET /v1/testers: just how many signed up, for the website's progress bar.
func (a *App) testerCount(w http.ResponseWriter, r *http.Request) {
	a.store.mu.Lock()
	n := len(a.store.db.Testers)
	a.store.mu.Unlock()
	send(w, http.StatusOK, map[string]int{"count": n})
}

// GET /v1/admin/testers: oldest first. DELETE /v1/admin/testers/{email} removes one (or "all" clears the list).
func (a *App) adminTesters(w http.ResponseWriter, r *http.Request) {
	a.store.mu.Lock()
	out := append([]Tester{}, a.store.db.Testers...)
	a.store.mu.Unlock()
	sort.SliceStable(out, func(i, j int) bool { return out[i].At < out[j].At })
	send(w, http.StatusOK, out)
}

func (a *App) adminDropTester(w http.ResponseWriter, r *http.Request) {
	email := strings.ToLower(r.PathValue("email"))
	a.store.mu.Lock()
	before := len(a.store.db.Testers)
	if email == "all" {
		a.store.db.Testers = nil
	} else {
		kept := a.store.db.Testers[:0]
		for _, t := range a.store.db.Testers {
			if t.Email != email {
				kept = append(kept, t)
			}
		}
		a.store.db.Testers = kept
	}
	changed := len(a.store.db.Testers) != before
	a.store.mu.Unlock()
	if !changed && email != "all" {
		fail(w, http.StatusNotFound, "no such tester")
		return
	}
	a.store.markDirty()
	send(w, http.StatusOK, map[string]bool{"ok": true})
}
