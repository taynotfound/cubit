package main

import (
	"strings"
	"testing"
	"time"

	"encoding/json"
)

const testAdmin = "admin-token-for-tests-123456"

func (h *harness) signUp(name string) (tok, id, code string) {
	h.app.limits = newLimiter()
	_, reg := h.call("POST", "/v1/register", "", map[string]string{"name": name})
	tok = reg["token"].(string)
	id, _, _ = strings.Cut(tok, ".")
	return tok, id, h.app.store.db.Devices[id].Code
}

func TestInactiveAccountsAreCleanedUp(t *testing.T) {
	h := newHarness(t)
	db := &h.app.store.db
	_, blank, _ := h.signUp("Blank")
	_, friended, fcode := h.signUp("Friended")
	_, banned, _ := h.signUp("Banned")
	_, maker, _ := h.signUp("Maker")
	_, held, _ := h.signUp("HeldRun")
	_, dev, _ := h.signUp("Boss")
	_, old, _ := h.signUp("Old")
	_, older, _ := h.signUp("Unknown")
	tok, active, _ := h.signUp("Active")
	usedTok, used, _ := h.signUp("BlankUsed")
	db.Devices[banned].Banned = true
	db.Devices[dev].Dev = true
	db.Devices[old].XP, db.Devices[older].XP, db.Devices[active].XP = 500, 500, 500
	db.Devices[older].Seen = 0 // from before days were kept, and not yet given one
	db.Devices[active].Friends = []string{fcode}
	db.Cubes = map[string]*CommunityCube{"c1": {ID: "c1", Author: maker}}
	db.Held = []Held{{Score: Score{Device: held, RunID: "r"}}}
	counts := func(empty, unused int) {
		t.Helper()
		if _, o := h.call("GET", "/v1/admin/inactive", testAdmin, nil); o["empty"] != float64(empty) || o["unused"] != float64(unused) {
			t.Fatalf("want %d empty, %d unused: %v", empty, unused, o)
		}
	}
	h.now = h.now.Add(29 * 24 * time.Hour)
	counts(0, 0)
	h.call("GET", "/v1/me", usedTok, nil) // opening the app counts as use
	h.now = h.now.Add(24 * time.Hour)
	counts(1, 0)
	if code, _ := h.call("POST", "/v1/admin/inactive", tok, map[string]string{"kind": "empty"}); code == 200 {
		t.Fatal("a player cleaned up accounts")
	}
	if code, _ := h.call("POST", "/v1/admin/inactive", testAdmin, map[string]string{"kind": "all"}); code != 400 {
		t.Fatalf("unknown kind: %d", code)
	}
	if _, o := h.call("POST", "/v1/admin/inactive", testAdmin, map[string]string{"kind": "empty"}); o["deleted"] != float64(1) || db.Devices[blank] != nil {
		t.Fatalf("empty accounts: %v", o)
	}
	h.now = h.now.Add(334 * 24 * time.Hour)
	h.call("GET", "/v1/me", tok, nil)
	h.now = h.now.Add(24 * time.Hour)
	counts(1, 2) // Unknown isn't counted before it's known since when days are kept
	db.SeenSince = int(h.now.Unix()/86400) - 364
	counts(1, 2)
	db.SeenSince--
	counts(1, 3)
	db.SeenSince = 0
	counts(1, 2) // BlankUsed; Old and Friended (somebody's friend, so not empty)
	h.app.cleanAccounts()
	if len(db.Devices) != 9 {
		t.Fatal("cleaned up without being switched on")
	}
	h.call("POST", "/v1/admin/settings", testAdmin, map[string]bool{"cleanAccounts": true})
	h.app.cleanAccounts()
	for _, id := range []string{old, used, friended} {
		if db.Devices[id] != nil {
			t.Fatalf("still there: %s", id)
		}
	}
	for _, id := range []string{banned, maker, held, dev, older, active} {
		if db.Devices[id] == nil {
			t.Fatalf("deleted: %s", id)
		}
	}
}

// Nothing of a deleted player is left in the file (docs/delete.html promises it), and nobody else loses anything.
func TestDeletingAPlayerLeavesNoTrace(t *testing.T) {
	h := newHarness(t)
	db := &h.app.store.db
	tok, gone, gcode := h.signUp("Goner")
	_, stays, scode := h.signUp("Stayer")
	g, s := db.Devices[gone], db.Devices[stays]
	g.Club, s.Club = "CLUBBB", "CLUBBB"
	db.Clubs = map[string]*Club{"CLUBBB": {Code: "CLUBBB", Name: "Two", Owner: gone, Members: []string{gone, stays}}}
	g.Friends = []string{scode}
	s.Friends, s.Requests, s.InvitedBy = []string{gcode}, []string{gcode}, gcode
	s.Inbox = []Note{{ID: "1", From: gcode}, {ID: "2", From: "FFFFFFFF"}}
	db.Scores = []Score{{RunID: "a", Device: gone}, {RunID: "b", Device: stays}}
	db.Held = []Held{{Score: Score{RunID: "c", Device: gone}}}
	db.Endless = map[string]*EndlessRun{"e": {Device: gone}, "f": {Device: stays}}
	db.EndlessDaily = []EndlessScore{{Device: gone}, {Device: stays}}
	db.Reports = []Report{{Code: scode, By: gone}, {Code: gcode, By: stays}, {Code: "FFFFFFFF", By: stays}}
	db.Cubes = map[string]*CommunityCube{"g": {ID: "g", Author: gone}, "s": {ID: "s", Author: stays, Likes: []string{gone, stays},
		Winners: []string{gone}, Reporters: []string{gone}, Ratings: map[string]int{gone: 1, stays: 2}}}
	db.World = &World{Clears: map[string]int{gone: 3, stays: 4}, History: []WorldWin{{Winner: "Goner", Code: gcode}, {Winner: "Stayer", Code: scode}}}
	h.app.runs["r1"] = &Run{ID: "r1", Device: gone}
	h.app.runs["r2"] = &Run{ID: "r2", Device: stays}

	P := "/v1/admin/devices/" + gone
	if code, _ := h.call("DELETE", P, tok, nil); code == 200 {
		t.Fatal("deleted without the admin key")
	}
	g.Banned = true
	if code, _ := h.call("DELETE", P, testAdmin, nil); code != 409 || db.Devices[gone] == nil {
		t.Fatalf("banned player: %d", code)
	}
	g.Banned = false
	if code, o := h.call("DELETE", P, testAdmin, nil); code != 200 || o["deleted"] != float64(1) {
		t.Fatalf("delete: %d %v", code, o)
	}
	raw, _ := json.Marshal(db)
	for _, x := range []string{gone, gcode, "Goner"} {
		if strings.Contains(string(raw), x) {
			t.Fatalf("%q is still in the database: %s", x, raw)
		}
	}
	if len(db.Scores) != 1 || len(db.Endless) != 1 || len(db.EndlessDaily) != 1 || len(db.Reports) != 1 || len(db.Cubes) != 1 || len(s.Inbox) != 1 ||
		len(db.Cubes["s"].Likes) != 1 || db.Clubs["CLUBBB"].Owner != stays || db.World.History[1].Winner != "Stayer" || len(h.app.runs) != 1 {
		t.Fatalf("someone else lost something: %s", raw)
	}
	if code, _ := h.call("GET", "/v1/me", tok, nil); code != 401 { // what makes the app sign up again
		t.Fatalf("deleted player's token: %d", code)
	}
	if code, _ := h.call("DELETE", P, testAdmin, nil); code != 404 {
		t.Fatalf("deleted twice: %d", code)
	}
}
