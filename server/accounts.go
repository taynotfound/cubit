package main

import (
	"log"
	"net/http"
	"slices"
	"time"
)

// Deleting players: one by hand (a duplicate, or someone who asked), and the ones nobody uses any more. Turning
// rankings on makes an account, so a reinstall, a second phone or a backup restored after setup leaves one behind.

const (
	emptyDays  = 30  // an account that never did anything goes after this many days
	unusedDays = 365 // one with progress goes when its app hasn't called for this many days
)

// inactive lists the accounts that may be cleaned up: those that never did anything, and those with progress that
// nobody has used for a year. Never on either list: the developer, banned players (deleted, they could simply sign up
// again), makers of community cubes others can play, and anyone with a run waiting for review. Call with mu held.
func (s *Store) inactive(now time.Time) (empty, unused []string) {
	today := int(now.Unix() / 86400)
	keep := map[string]bool{} // device ids
	for _, c := range s.db.Cubes {
		keep[c.Author] = true
	}
	for _, h := range s.db.Held {
		keep[h.Score.Device] = true
	}
	if s.db.World != nil {
		for id := range s.db.World.Clears {
			keep[id] = true
		}
	}
	known := map[string]bool{} // codes somebody has as a friend
	for _, d := range s.db.Devices {
		for _, c := range d.Friends {
			known[c] = true
		}
	}
	for id, d := range s.db.Devices {
		if d.Dev || d.Banned || keep[id] {
			continue
		}
		if d.blank() && !known[d.Code] {
			// Losing one of these costs its player nothing: the app signs up again by itself.
			if today-max(d.Seen, int(d.Created/86400)) >= emptyDays {
				empty = append(empty, id)
			}
			continue
		}
		// Seen is 0 for players who haven't called since it is kept, so it counts from there; a new board has no such players.
		last := d.Seen
		if last == 0 {
			last = s.db.SeenSince
		}
		if last > 0 && today-last >= unusedDays {
			unused = append(unused, id)
		}
	}
	return empty, unused
}

// blank says whether the player never did anything here: no verified run, nobody added, nothing written or joined.
func (d *Device) blank() bool {
	return d.Runs == 0 && d.XP == 0 && d.EndlessBest == 0 && d.WorldCubes == 0 && d.WorldWins == 0 && len(d.Friends) == 0 &&
		len(d.Requests) == 0 && d.Bio == "" && d.Club == "" && d.Profile == nil && d.Invited == 0
}

// dropDevices deletes players and everything that leads back to them (docs/delete.html is the promise). Runs in play
// are the App's: see deleteDevices. Call with mu held.
func (s *Store) dropDevices(ids []string) int {
	gone, codes := map[string]bool{}, map[string]bool{}
	for _, id := range ids {
		if d := s.db.Devices[id]; d != nil {
			gone[id], codes[d.Code] = true, true
			s.leaveClub(id, d)
		}
	}
	if len(gone) == 0 {
		return 0
	}
	byID := func(id string) bool { return gone[id] }
	byCode := func(c string) bool { return codes[c] }
	s.db.Scores = slices.DeleteFunc(s.db.Scores, func(x Score) bool { return gone[x.Device] })
	s.db.Held = slices.DeleteFunc(s.db.Held, func(x Held) bool { return gone[x.Score.Device] })
	s.db.EndlessDaily = slices.DeleteFunc(s.db.EndlessDaily, func(x EndlessScore) bool { return gone[x.Device] })
	s.db.Speed = slices.DeleteFunc(s.db.Speed, func(x SpeedTime) bool { return gone[x.Device] })
	s.db.Reports = slices.DeleteFunc(s.db.Reports, func(x Report) bool { return gone[x.By] || codes[x.Code] })
	for id, e := range s.db.Endless {
		if gone[e.Device] {
			delete(s.db.Endless, id)
		}
	}
	for id, c := range s.db.Cubes {
		if gone[c.Author] {
			delete(s.db.Cubes, id)
			continue
		}
		c.Likes = slices.DeleteFunc(c.Likes, byID)
		c.Winners = slices.DeleteFunc(c.Winners, byID)
		c.Reporters = slices.DeleteFunc(c.Reporters, byID)
		for x := range gone {
			delete(c.Ratings, x)
		}
	}
	if w := s.db.World; w != nil {
		for x := range gone {
			delete(w.Clears, x)
		}
		for i := range w.History {
			if h := &w.History[i]; codes[h.Code] {
				h.Winner, h.Code = "Player", ""
			}
		}
	}
	for x := range gone {
		delete(s.db.Devices, x)
	}
	for _, d := range s.db.Devices {
		d.Friends = slices.DeleteFunc(d.Friends, byCode)
		d.Requests = slices.DeleteFunc(d.Requests, byCode)
		d.Inbox = slices.DeleteFunc(d.Inbox, func(n Note) bool { return codes[n.From] })
		if codes[d.InvitedBy] {
			d.InvitedBy = ""
		}
	}
	s.markDirty()
	return len(gone)
}

// deleteDevices deletes the players pick returns (called with the store locked), their runs in play included.
func (a *App) deleteDevices(why string, pick func() []string) int {
	a.store.mu.Lock()
	ids := pick()
	n := a.store.dropDevices(ids)
	a.store.mu.Unlock()
	if n == 0 {
		return 0
	}
	a.mu.Lock()
	for id, r := range a.runs {
		if slices.Contains(ids, r.Device) {
			delete(a.runs, id)
		}
	}
	a.mu.Unlock()
	log.Printf("deleted %d players: %s", n, why)
	return n
}

// cleanAccounts deletes the inactive accounts, when the admin has switched that on. Run by the janitor.
func (a *App) cleanAccounts() {
	a.deleteDevices("inactive, cleaned up automatically", func() []string {
		if a.store.db.Settings == nil || !a.store.db.Settings.CleanAccounts {
			return nil
		}
		empty, unused := a.store.inactive(a.now())
		return append(empty, unused...)
	})
}

// GET /v1/admin/inactive: how many accounts a clean-up would delete. POST {"kind":"empty"|"unused"} deletes them.
func (a *App) adminInactive(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodPost {
		var b struct{ Kind string }
		if !decode(w, r, 256, &b) {
			return
		}
		if b.Kind != "empty" && b.Kind != "unused" {
			fail(w, http.StatusBadRequest, "kind is empty or unused")
			return
		}
		n := a.deleteDevices("inactive ("+b.Kind+"), by the admin", func() []string {
			empty, unused := a.store.inactive(a.now())
			if b.Kind == "empty" {
				return empty
			}
			return unused
		})
		send(w, http.StatusOK, map[string]int{"deleted": n})
		return
	}
	a.store.mu.Lock()
	empty, unused := a.store.inactive(a.now())
	all := len(a.store.db.Devices)
	auto := a.store.db.Settings != nil && a.store.db.Settings.CleanAccounts
	a.store.mu.Unlock()
	send(w, http.StatusOK, map[string]any{"empty": len(empty), "unused": len(unused), "players": all, "auto": auto, "emptyDays": emptyDays, "unusedDays": unusedDays})
}

// DELETE /v1/admin/devices/{id}: deletes one player for good.
func (a *App) adminDropDevice(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	a.store.mu.Lock()
	d := a.store.db.Devices[id]
	banned := d != nil && d.Banned
	a.store.mu.Unlock()
	switch {
	case d == nil:
		fail(w, http.StatusNotFound, "no such device")
		return
	case banned:
		fail(w, http.StatusConflict, "deleting a banned player lets them sign up again: unban first if you mean it")
		return
	}
	n := a.deleteDevices("by the admin", func() []string { return []string{id} })
	send(w, http.StatusOK, map[string]int{"deleted": n})
}
