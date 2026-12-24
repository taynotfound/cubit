package main

import (
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"net/http"
	"sort"
	"strings"
)

// Crash reports from the app. They carry no device token, friend code or name: only the app version, the Android
// version, the phone model and the stack trace, so they can't be tied to a player. The app sends them only while
// global rankings are on and its "Send crash reports" switch is too. The same crash from many phones is one entry
// with a count. Anyone can send one, so when the list is full the one seen least often goes, and only so many new ones
// are taken a day: made-up crashes can't push out the ones players really have.

const (
	maxCrashes = 200
	newCrashes = 40 // distinct crashes a day; the app keeps one that is turned away and sends it on a later start
)

type Crash struct {
	ID      string `json:"id"` // hash of the version and trace: the same crash is one entry
	Version string `json:"version"`
	Android int    `json:"android"`
	Model   string `json:"model"`
	Trace   string `json:"trace"`
	Count   int    `json:"count"`
	First   int64  `json:"first"`
	Last    int64  `json:"last"`
}

func clip(s string, n int) string {
	s = strings.ToValidUTF8(s, "")
	if len(s) > n {
		s = s[:n]
	}
	return strings.ToValidUTF8(s, "")
}

// dropCrash makes room for a new crash: the one seen least often goes, the one seen longest ago among those.
// Call with mu held.
func (s *Store) dropCrash() {
	least := 0
	for i, c := range s.db.Crashes {
		if l := s.db.Crashes[least]; c.Count < l.Count || c.Count == l.Count && c.Last < l.Last {
			least = i
		}
	}
	s.db.Crashes = append(s.db.Crashes[:least], s.db.Crashes[least+1:]...)
}

// POST /v1/crash {version, android, model, trace}
func (a *App) crashReport(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Version string `json:"version"`
		Android int    `json:"android"`
		Model   string `json:"model"`
		Trace   string `json:"trace"`
	}
	if !decode(w, r, 24<<10, &in) {
		return
	}
	in.Version, in.Model, in.Trace = clip(strings.TrimSpace(in.Version), 24), clip(strings.TrimSpace(in.Model), 60), clip(in.Trace, 16<<10)
	if in.Version == "" || in.Trace == "" || in.Android < 0 || in.Android > 100 {
		fail(w, http.StatusBadRequest, "bad crash report")
		return
	}
	ip, _ := a.clientIP(r)
	if !a.limits.allow("crash:"+ipKey(ip), 5, 1) || !a.limits.allow("crash:*", 60, 30) {
		fail(w, http.StatusTooManyRequests, "slow down")
		return
	}
	h := sha256.Sum256([]byte(in.Version + "\n" + in.Trace))
	id := hex.EncodeToString(h[:6])
	now := a.now().Unix()
	a.store.mu.Lock()
	var c *Crash
	for i := range a.store.db.Crashes {
		if a.store.db.Crashes[i].ID == id {
			c = &a.store.db.Crashes[i]
		}
	}
	isNew := c == nil
	if isNew {
		if day := int(now / 86400); a.store.crashDay != day { // also after a restart: count what's here from today
			a.store.crashDay, a.store.crashNew = day, 0
			for _, x := range a.store.db.Crashes {
				if int(x.First/86400) == day {
					a.store.crashNew++
				}
			}
		}
		// Of those, one address gets ten and then one every 2 hours.
		if a.store.crashNew >= newCrashes || !a.limits.allow("crashnew:"+ipKey(ip), 10, 1.0/120) {
			a.store.mu.Unlock()
			fail(w, http.StatusTooManyRequests, "enough new crashes for today")
			return
		}
		a.store.crashNew++
		if len(a.store.db.Crashes) >= maxCrashes {
			a.store.dropCrash()
		}
		a.store.db.Crashes = append(a.store.db.Crashes, Crash{ID: id, Version: in.Version, Android: in.Android, Model: in.Model, Trace: in.Trace, First: now})
		c = &a.store.db.Crashes[len(a.store.db.Crashes)-1]
	}
	c.Count++
	c.Last = now
	a.store.mu.Unlock()
	a.store.markDirty()
	if isNew {
		first, _, _ := strings.Cut(in.Trace, "\n")
		a.notifyAdmin(fmt.Sprintf("New crash in %s (Android %d, %s): %s", in.Version, in.Android, in.Model, clip(first, 200)))
	}
	send(w, http.StatusOK, map[string]bool{"ok": true})
}

// GET /v1/admin/crashes: most recently seen first. DELETE /v1/admin/crashes/{id} clears one once it's fixed.
func (a *App) adminCrashes(w http.ResponseWriter, r *http.Request) {
	a.store.mu.Lock()
	out := append([]Crash{}, a.store.db.Crashes...)
	a.store.mu.Unlock()
	sort.SliceStable(out, func(i, j int) bool { return out[i].Last > out[j].Last })
	send(w, http.StatusOK, out)
}

func (a *App) adminDropCrash(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	a.store.mu.Lock()
	kept := a.store.db.Crashes[:0]
	found := false
	for _, c := range a.store.db.Crashes {
		if c.ID == id {
			found = true
			continue
		}
		kept = append(kept, c)
	}
	a.store.db.Crashes = kept
	a.store.mu.Unlock()
	if !found {
		fail(w, http.StatusNotFound, "no such crash")
		return
	}
	a.store.markDirty()
	send(w, http.StatusOK, map[string]bool{"ok": true})
}
