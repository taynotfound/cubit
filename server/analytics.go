package main

import (
	"net/http"
	"sort"
	"strconv"
	"time"
)

// Analytics for the admin panel: anonymous totals per UTC day. Nothing here is kept per player. A day's record holds
// counts only (runs started and won by level, mode, difficulty and app build, how many players played, how long ago
// they signed up), and the list of who has played today lives in memory and is thrown away at midnight. The page adds
// what the stored profiles already say: sign-ups per day, and how many verified runs players have.

const (
	statDays   = 120 // days of totals kept
	statLevels = 30  // campaign levels counted one by one; later ones share the last slot
	statAges   = 60  // days since signing up counted one by one; longer ago shares the last slot
	statApps   = 20  // app builds counted one by one per day; the build is whatever the app says, so the rest share otherApp
	otherApp   = "other"
)

// Tally is runs started, runs won, bumps on the won runs, and the seconds the won runs took.
type Tally [4]int

func (t *Tally) add(o Tally) {
	for i := range t {
		t[i] += o[i]
	}
}

// DayStats is one UTC day of totals.
type DayStats struct {
	Active    int `json:"active,omitempty"`    // players who started a run
	Fresh     int `json:"fresh,omitempty"`     // of those, players with no verified run yet
	FirstWins int `json:"firstWins,omitempty"` // players whose first verified run was this day
	Rejected  int `json:"rejected,omitempty"`  // submitted runs that didn't verify
	// Runs by where they were played, by difficulty and by app build ("old": an app from before 1.12, which sent none).
	Modes map[string]*Tally `json:"modes,omitempty"`
	Diffs map[string]*Tally `json:"diffs,omitempty"`
	Apps  map[string]*Tally `json:"apps,omitempty"`
	// Campaign runs by app build, then by level (index level-1, the last slot for every level past statLevels).
	Levels map[string][]Tally `json:"levels,omitempty"`
	Ages   []int              `json:"ages,omitempty"`  // Active, split by days since the player signed up
	Hours  []int              `json:"hours,omitempty"` // runs started, by UTC hour
}

func bump(m *map[string]*Tally, key string, i, n int) {
	if *m == nil {
		*m = map[string]*Tally{}
	}
	t := (*m)[key]
	if t == nil {
		t = &Tally{}
		(*m)[key] = t
	}
	t[i] += n
}

func (ds *DayStats) level(app string, level int) *Tally {
	if ds.Levels == nil {
		ds.Levels = map[string][]Tally{}
	}
	if ds.Levels[app] == nil {
		ds.Levels[app] = make([]Tally, statLevels+1)
	}
	return &ds.Levels[app][min(max(level, 1), statLevels+1)-1]
}

// appKey names the app build a run came from. Apps before 1.12 send none.
func appKey(build int) string {
	if build < 1 || build > 1_000_000 {
		return "old"
	}
	return strconv.Itoa(build)
}

// app is the name a run's build is counted under this day.
func (ds *DayStats) app(key string) string {
	if key == "old" || ds.Apps[key] != nil || len(ds.Apps) < statApps {
		return key
	}
	return otherApp
}

// statsFor returns the record for now's day, making it (and dropping days past statDays) when the day is new.
// Call with the store locked.
func (s *Store) statsFor(now time.Time) (*DayStats, int) {
	day := int(now.Unix() / 86400)
	if s.db.Stats == nil {
		s.db.Stats = map[int]*DayStats{}
	}
	ds := s.db.Stats[day]
	if ds == nil {
		ds = &DayStats{}
		s.db.Stats[day] = ds
		for d := range s.db.Stats {
			if d <= day-statDays {
				delete(s.db.Stats, d)
			}
		}
	}
	return ds, day
}

// countStart adds a started run to today's totals. Call with the store locked.
func (s *Store) countStart(dev string, d *Device, run *Run, now time.Time) {
	ds, day := s.statsFor(now)
	if s.seenDay != day || s.seen == nil {
		// Who has played today is only ever in memory. After a restart, players who already won a run today are known
		// from their recent runs; one who only started runs before the restart is counted a second time.
		s.seenDay, s.seen = day, map[string]bool{}
		if ds.Active > 0 {
			for id, x := range s.db.Devices {
				if n := len(x.Recent); n > 0 && int(x.Recent[n-1].At/86400) == day {
					s.seen[id] = true
				}
			}
		}
	}
	if !s.seen[dev] {
		s.seen[dev] = true
		ds.Active++
		if d.Runs == 0 {
			ds.Fresh++
		}
		if ds.Ages == nil {
			ds.Ages = make([]int, statAges+1)
		}
		ds.Ages[min(max(day-int(d.Created/86400), 0), statAges)]++
	}
	if ds.Hours == nil {
		ds.Hours = make([]int, 24)
	}
	ds.Hours[now.UTC().Hour()]++
	s.tally(ds, run, 0, 1)
	s.statsChanged = true
}

// countWin adds a run that verified and wasn't held. ms is how long it took, no longer than the server saw it open.
// first: it was the player's first verified run. Call with the store locked.
func (s *Store) countWin(run *Run, bumps int, ms int64, first bool, now time.Time) {
	ds, _ := s.statsFor(now)
	if first {
		ds.FirstWins++
	}
	s.tally(ds, run, 1, 1)
	s.tally(ds, run, 2, bumps)
	s.tally(ds, run, 3, int(ms/1000))
	s.statsChanged = true
}

func (s *Store) tally(ds *DayStats, run *Run, i, n int) {
	bump(&ds.Modes, run.Mode, i, n)
	bump(&ds.Diffs, run.Diff, i, n)
	app := ds.app(run.App)
	bump(&ds.Apps, app, i, n)
	if run.Mode == "campaign" {
		ds.level(app, run.Level)[i] += n
	}
}

// statsSaver writes the totals out once a minute when they changed. Run starts change nothing else on disk, so they
// don't each cost a write of the whole database.
func (s *Store) statsSaver() {
	for range time.Tick(time.Minute) {
		s.mu.Lock()
		changed := s.statsChanged
		s.statsChanged = false
		s.mu.Unlock()
		if changed {
			s.markDirty()
		}
	}
}

// ---------- the admin page's numbers ----------

type dayOut struct {
	Day       int `json:"day"`
	Signups   int `json:"signups"`
	Active    int `json:"active"`
	Fresh     int `json:"fresh"`
	FirstWins int `json:"firstWins"`
	Starts    int `json:"starts"`
	Wins      int `json:"wins"`
	Rejected  int `json:"rejected"`
}

type levelOut struct {
	Level  int `json:"level"`
	Starts int `json:"starts"`
	Wins   int `json:"wins"`
	Bumps  int `json:"bumps"`
	Secs   int `json:"secs"`
}

type namedTally struct {
	Name   string `json:"name"`
	Starts int    `json:"starts"`
	Wins   int    `json:"wins"`
}

// cohortOut is one week of sign-ups and how many of them played again later. Back[i] is {came back, could have}:
// players who played on the i-th of cohortAges days after signing up, out of those whose day that was is over and
// counted. Kept is from the profiles instead: players whose latest verified run came at least 1, 7 and 30 days after
// signing up. It is left out for weeks from before profiles kept the time of a player's latest runs (app 1.8).
type cohortOut struct {
	Day  int      `json:"day"` // the week's first day (a Thursday, like the weekly challenge)
	Size int      `json:"size"`
	Back [][2]int `json:"back"`
	Kept []int    `json:"kept,omitempty"`
}

var cohortAges = []int{1, 3, 7, 14, 30}
var keptAges = [3]int{1, 7, 30}
var runSteps = []int{1, 2, 3, 5, 10, 25, 50, 100}

func sortedTallies(m map[string]*Tally) []namedTally {
	out := []namedTally{}
	for k, t := range m {
		out = append(out, namedTally{k, t[0], t[1]})
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Starts != out[j].Starts {
			return out[i].Starts > out[j].Starts
		}
		return out[i].Name < out[j].Name
	})
	return out
}

// adminAnalytics is the Analytics page: ?days=7, 30 or 90 picks the period for everything counted per day.
func (a *App) adminAnalytics(w http.ResponseWriter, r *http.Request) {
	days, _ := strconv.Atoi(r.URL.Query().Get("days"))
	if days != 7 && days != 90 {
		days = 30
	}
	now := a.now()
	today := int(now.Unix() / 86400)
	from := today - days + 1

	a.store.mu.Lock()
	defer a.store.mu.Unlock()
	db := &a.store.db

	since := 0
	for d := range db.Stats {
		if since == 0 || d < since {
			since = d
		}
	}

	// From the profiles: sign-ups per day, verified runs per player, and when each player last won a run.
	signups := map[int]int{}
	atLeast := make([]int, len(runSteps))
	won := [3]int{} // players with a verified run today, in the last 7 days, in the last 30
	type weekly struct {
		size int
		kept [3]int
	}
	weeks := map[int]*weekly{}
	keptSince := 0 // the day of the oldest "latest run" any profile still holds
	for _, d := range db.Devices {
		born := int(d.Created / 86400)
		signups[born]++
		for i, n := range runSteps {
			if d.Runs >= n {
				atLeast[i]++
			}
		}
		wk := weeks[utcWeek(born)]
		if wk == nil {
			wk = &weekly{}
			weeks[utcWeek(born)] = wk
		}
		wk.size++
		if n := len(d.Recent); n > 0 {
			last := int(d.Recent[n-1].At / 86400)
			if at := int(d.Recent[0].At / 86400); keptSince == 0 || at < keptSince {
				keptSince = at
			}
			for i, span := range []int{0, 6, 29} {
				if last >= today-span {
					won[i]++
				}
			}
			for i, age := range keptAges {
				if last-born >= age {
					wk.kept[i]++
				}
			}
		}
	}

	out := []dayOut{}
	modes, diffs, apps := map[string]*Tally{}, map[string]*Tally{}, map[string]*Tally{}
	levels := map[string][]Tally{"all": make([]Tally, statLevels+1)}
	hours := make([]int, 24)
	merge := func(into map[string]*Tally, m map[string]*Tally) {
		for k, t := range m {
			if into[k] == nil {
				into[k] = &Tally{}
			}
			into[k].add(*t)
		}
	}
	for d := from; d <= today; d++ {
		o := dayOut{Day: d, Signups: signups[d]}
		if ds := db.Stats[d]; ds != nil {
			o.Active, o.Fresh, o.FirstWins, o.Rejected = ds.Active, ds.Fresh, ds.FirstWins, ds.Rejected
			for _, t := range ds.Modes {
				o.Starts += t[0]
				o.Wins += t[1]
			}
			merge(modes, ds.Modes)
			merge(diffs, ds.Diffs)
			merge(apps, ds.Apps)
			for app, ls := range ds.Levels {
				if levels[app] == nil {
					levels[app] = make([]Tally, statLevels+1)
				}
				for i := range ls {
					if i <= statLevels {
						levels[app][i].add(ls[i])
						levels["all"][i].add(ls[i])
					}
				}
			}
			for h, n := range ds.Hours {
				if h < 24 {
					hours[h] += n
				}
			}
		}
		out = append(out, o)
	}
	levelsOut := map[string][]levelOut{}
	for app, ls := range levels {
		rows := []levelOut{}
		for i, t := range ls {
			if t[0] > 0 || t[1] > 0 {
				rows = append(rows, levelOut{i + 1, t[0], t[1], t[2], t[3]})
			}
		}
		levelsOut[app] = rows
	}

	// The last twelve weeks of sign-ups, newest first, and how many came back.
	cohorts := []cohortOut{}
	for wk := utcWeek(today); wk > utcWeek(today)-12; wk-- {
		first := wk*7 - 3
		c := cohortOut{Day: first, Back: make([][2]int, len(cohortAges))}
		if x := weeks[wk]; x != nil {
			c.Size = x.size
			if keptSince > 0 && first >= keptSince {
				c.Kept = x.kept[:]
			}
		}
		for i, age := range cohortAges {
			for born := first; born < first+7; born++ {
				// Only days that are over, and that were counted from their start.
				if played := born + age; played < today && since > 0 && played > since {
					c.Back[i][1] += signups[born]
					if ds := db.Stats[played]; ds != nil && age < len(ds.Ages) {
						c.Back[i][0] += ds.Ages[age]
					}
				}
			}
		}
		cohorts = append(cohorts, c)
	}

	send(w, http.StatusOK, map[string]any{
		"today": today, "days": days, "since": since,
		"registered": len(db.Devices), "wonToday": won[0], "won7": won[1], "won30": won[2],
		"byDay": out, "levels": levelsOut, "levelCap": statLevels + 1,
		"modes": sortedTallies(modes), "diffs": sortedTallies(diffs), "apps": sortedTallies(apps), "hours": hours,
		"runSteps": runSteps, "atLeast": atLeast,
		"cohortAges": cohortAges, "keptAges": keptAges, "cohorts": cohorts,
	})
}
