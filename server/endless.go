package main

import (
	"crypto/rand"
	"encoding/binary"
	"net/http"
	"sort"
	"strconv"
)

// An endless run: cube after cube on one seed, each one verified as its own ranked run (mode "endless"). The server
// keeps the count, so a run only grows by cubes it has seen cleared. Daily endless runs share the day's seed.
type EndlessRun struct {
	Device  string `json:"device"`
	Seed    int64  `json:"seed"`
	Day     int    `json:"day,omitempty"` // daily endless: days since 1970
	Cleared int    `json:"cleared"`       // cubes the server has seen cleared: the run's length on the boards
	// Next is the cube the run goes on with (from 0). It runs ahead of Cleared once a cube's result never got here:
	// the phone was offline, the open run timed out over a long pause, the server restarted. The phone plays on
	// either way, so the count has to as well; before this, one lost cube made every later one fail to verify.
	Next    int   `json:"next,omitempty"`
	Started int64 `json:"started"`
	// Waiting: how many of its cubes are held for review. Until they are approved the run stays off the boards.
	Waiting int `json:"waiting,omitempty"`
	// Held: a cube of the run was rejected in review (or held before Waiting existed). Off the boards for good.
	Held bool `json:"held,omitempty"`
}

// How many cubes past the expected one a result is tried against, for apps that don't say which cube they are on
// (before 1.12.1): enough for a few cubes in a row played without a connection.
const endlessLookahead = 6

// next is the cube the run goes on with. Runs stored before Next existed never skipped a cube.
func (e *EndlessRun) next() int { return max(e.Next, e.Cleared) }

func endlessLabel(day, k int) string {
	if day > 0 {
		return "Daily endless · cube " + strconv.Itoa(k+1)
	}
	return "Endless cube " + strconv.Itoa(k+1)
}

// EndlessScore is a player's best daily endless run on one day.
type EndlessScore struct {
	Device string `json:"device"`
	Day    int    `json:"day"`
	Cubes  int    `json:"cubes"`
	Time   int64  `json:"time"`
}

type endlessView struct {
	Name  string `json:"name"`
	Level int    `json:"level"`
	Cubes int    `json:"cubes"`
	Code  string `json:"code,omitempty"`
}

// startEndless opens an endless run and hands back its seed: random, or the day's for a daily endless run.
func (a *App) startEndless(w http.ResponseWriter, r *http.Request) {
	dev, _, code := a.auth(r)
	if code != 0 {
		fail(w, code, "not signed in")
		return
	}
	if !a.limits.allow("endless:"+dev, 10, 10) {
		fail(w, http.StatusTooManyRequests, "slow down")
		return
	}
	var b struct{ Daily bool }
	if !decode(w, r, 256, &b) {
		return
	}
	e := &EndlessRun{Device: dev, Started: a.now().Unix()}
	if b.Daily {
		e.Day = int(a.now().Unix() / 86400)
		e.Seed = dailyEndlessSeed(e.Day)
	} else {
		var buf [8]byte
		rand.Read(buf[:])
		e.Seed = int64(binary.BigEndian.Uint64(buf[:]))
	}
	id := randID(12)
	a.store.mu.Lock()
	if a.store.db.Endless == nil {
		a.store.db.Endless = map[string]*EndlessRun{}
	}
	// Keep at most 3 open endless runs per player: a fourth drops the oldest.
	var mine []string
	for k, x := range a.store.db.Endless {
		if x.Device == dev {
			mine = append(mine, k)
		}
	}
	sort.Slice(mine, func(i, j int) bool { return a.store.db.Endless[mine[i]].Started < a.store.db.Endless[mine[j]].Started })
	for len(mine) >= 3 {
		delete(a.store.db.Endless, mine[0])
		mine = mine[1:]
	}
	a.store.db.Endless[id] = e
	a.store.mu.Unlock()
	a.store.markDirty()
	send(w, http.StatusOK, map[string]any{"id": id, "seed": strconv.FormatInt(e.Seed, 10), "day": e.Day})
}

// endlessCleared books cube k of endless run id as cleared, unless the run is already past it: a cube counts once.
// Call with the store's mu held. A cube held for review still moves the run on (the app is already on the next
// cube), but the run counts for no best and no board while one of its cubes waits.
func (s *Store) endlessCleared(id string, k int, d *Device, dev string, now int64, held bool) {
	e := s.db.Endless[id]
	if e == nil || e.Device != dev || k < e.next() {
		return
	}
	e.Next = k + 1
	e.Cleared++
	e.Started = now // pruning counts from the last cleared cube
	if held {
		e.Waiting++
	}
	s.endlessBook(e, d, dev, now)
}

// endlessReviewed settles a held cube of endless run id: approved, the run is back on the boards once none of its
// cubes wait any more; rejected, it stays off them. Call with the store's mu held.
func (s *Store) endlessReviewed(id string, approved bool, now int64) {
	e := s.db.Endless[id]
	if e == nil {
		return
	}
	e.Waiting = max(0, e.Waiting-1)
	if !approved {
		e.Held = true
	}
	if d := s.db.Devices[e.Device]; d != nil {
		s.endlessBook(e, d, e.Device, now)
	}
}

// endlessBook puts the run's length on the player's best and the day's board, unless it is held or under review.
func (s *Store) endlessBook(e *EndlessRun, d *Device, dev string, now int64) {
	if e.Held || e.Waiting > 0 {
		return
	}
	if e.Day == 0 && e.Cleared > d.EndlessBest {
		d.EndlessBest = e.Cleared
	}
	if e.Day > 0 {
		for i := range s.db.EndlessDaily {
			if x := &s.db.EndlessDaily[i]; x.Device == dev && x.Day == e.Day {
				if e.Cleared > x.Cubes {
					x.Cubes, x.Time = e.Cleared, now
				}
				return
			}
		}
		s.db.EndlessDaily = append(s.db.EndlessDaily, EndlessScore{dev, e.Day, e.Cleared, now})
	}
}

// endlessBoard is the top 50: everyone's best endless run, or one day's daily endless runs (day > 0).
func (s *Store) endlessBoard(day int) []endlessView {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := []endlessView{}
	add := func(dev string, cubes int) {
		if d := s.db.Devices[dev]; d != nil && !d.Banned && cubes > 0 {
			out = append(out, endlessView{d.Name, playerLevel(d.XP), cubes, d.publicCode()})
		}
	}
	if day == 0 {
		for id, d := range s.db.Devices {
			add(id, d.EndlessBest)
		}
	} else {
		for _, x := range s.db.EndlessDaily {
			if x.Day == day {
				add(x.Device, x.Cubes)
			}
		}
	}
	sort.SliceStable(out, func(i, j int) bool { return out[i].Cubes > out[j].Cubes })
	if len(out) > 50 {
		out = out[:50]
	}
	return out
}

// pruneEndless drops endless runs untouched for 30 days and daily scores older than 60 days. A long run is played
// over weeks, with days off in between: at two days, as it was, a weekend away ended the counting.
func (s *Store) pruneEndless(now int64) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for id, e := range s.db.Endless {
		if now-e.Started > 30*86400 {
			delete(s.db.Endless, id)
		}
	}
	keep := s.db.EndlessDaily[:0]
	for _, x := range s.db.EndlessDaily {
		if now/86400-int64(x.Day) <= 60 {
			keep = append(keep, x)
		}
	}
	s.db.EndlessDaily = keep
}
