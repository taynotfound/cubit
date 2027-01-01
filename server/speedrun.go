package main

import (
	"errors"
	"fmt"
	"log"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"time"
)

// A day's speedrun: three cubes, the same for everyone, on one clock. It is one run of mode "speedrun" whose taps come
// in together at the end, cube by cube, and the server works out the time itself: the last tap plus speedBumpMs for
// every bump. Mirrors Speedrun.kt.
const (
	speedCubes  = 3
	speedBumpMs = 5_000
	speedBoard  = 50
	speedKeep   = 60 // days a day's times are kept
	// The clock stands still for about a second after each of the first two cubes, and the run is sent some two
	// seconds after the last tap. Anything beyond that and a slow connection means the phone's clock ran slow, and
	// here the clock is the score, so the run waits for review.
	speedSlackMs = 10_000
)

func speedSpec(day, k int) LevelSpec {
	return LevelSpec{N: 10, MaxLen: 8, Seed: int64(day)*4_000_037 + 11 + int64(k)*7_777}
}

// SpeedTime is a player's best speedrun of one day.
type SpeedTime struct {
	Device string `json:"device"`
	Day    int    `json:"day"`
	Ms     int64  `json:"ms"` // bumps included
	Bumps  int    `json:"bumps,omitempty"`
	Time   int64  `json:"time"` // when it came in: of two equal times the earlier one leads
	Taps   string `json:"taps"` // tapsKey of all its taps, to catch the same run sent in by someone else
}

type speedView struct {
	Name  string `json:"name"`
	Level int    `json:"level"`
	Ms    int64  `json:"ms"`
	Bumps int    `json:"bumps"`
	Code  string `json:"code,omitempty"`
}

// speedReplay plays a day's three cubes. The taps' times run on from cube to cube, without the seconds for bumps.
func speedReplay(day int, cubes [][]Move) (reps []Replay, all []Move, err error) {
	if len(cubes) != speedCubes {
		return nil, nil, errors.New("a speedrun is three cubes")
	}
	last := int64(0)
	for k, moves := range cubes {
		for _, m := range moves {
			if m.Arrow < 0 { // no lives, so Zen's rules, but without its take-backs
				return nil, nil, fmt.Errorf("cube %d: only taps in a speedrun", k+1)
			}
		}
		if len(moves) > 0 && moves[0].Ms < last {
			return nil, nil, fmt.Errorf("cube %d: clock went backwards", k+1)
		}
		rep, err := replay(generate(speedSpec(day, k)), difficulties["Zen"], moves, false)
		if err != nil {
			return nil, nil, fmt.Errorf("cube %d: %w", k+1, err)
		}
		last = rep.LastMs
		reps, all = append(reps, rep), append(all, moves...)
	}
	return reps, all, nil
}

// finishSpeedrun checks a speedrun's taps and books its time. The run has already been taken out of the open ones.
func (a *App) finishSpeedrun(w http.ResponseWriter, dev string, d *Device, run *Run, cubes [][][2]int64) {
	serverMs := a.now().Sub(run.Started).Milliseconds()
	moves := make([][]Move, len(cubes))
	var raw [][2]int64
	for k, c := range cubes {
		for _, m := range c {
			moves[k] = append(moves[k], Move{int(m[0]), m[1]})
		}
		raw = append(raw, c...)
	}
	reps, all, err := speedReplay(run.Day, moves)
	if err != nil {
		a.rejectRun(w, dev, run, err)
		return
	}
	var sum Replay // the whole run, for the checks that look at how it was tapped
	sc := Score{RunID: run.ID, Device: dev, Label: run.Label, Difficulty: run.Diff, Time: a.now().UnixMilli(), Size: 10, Day: run.Day}
	for k, r := range reps {
		sum.Cleared += r.Cleared
		sum.Mistakes += r.Mistakes
		sum.Gaps = append(sum.Gaps, r.Gaps...)
		sum.LastMs = r.LastMs
		s, _ := score(r, speedSpec(run.Day, k), difficulties[run.Diff], true, 0, serverMs)
		sc.Score += s
		sc.XP += int(float32(r.Cleared*3+60) * 0.6) // as the app counts it (speedCube in MainActivity.kt)
	}
	sc.Arrows, sc.Mistakes, sc.Ms = sum.Cleared, sum.Mistakes, sum.LastMs+int64(sum.Mistakes)*speedBumpMs
	t := SpeedTime{Device: dev, Day: run.Day, Ms: sc.Ms, Bumps: sum.Mistakes, Time: sc.Time, Taps: tapsKey(raw)}

	why := suspicion(sum, all, 0, serverMs)
	if late := serverMs - sum.LastMs; late > speedSlackMs {
		why = append(why, fmt.Sprintf("open for %dms more than its clock says", late))
	}
	a.store.mu.Lock()
	for _, x := range a.store.db.Speed {
		if x.Day == t.Day && x.Device != dev && x.Taps == t.Taps {
			why = append(why, "same taps at the same times as another player's speedrun")
			break
		}
	}
	if len(why) > 0 {
		if !d.Banned {
			a.store.hold(Held{Score: sc, Reasons: why, Speed: &t, Mode: run.Mode, App: run.App})
		}
		a.store.mu.Unlock()
		a.store.markDirty()
		log.Printf("hold %s speedrun %s: %s", dev[:8], run.ID[:8], strings.Join(why, "; "))
		send(w, http.StatusOK, map[string]any{"status": "review", "score": sc.Score, "xp": sc.XP, "ms": sc.Ms})
		return
	}
	before := playerLevel(d.XP)
	a.store.countWin(run, sc.Mistakes, min(sum.LastMs, serverMs), d.Runs == 0, a.now())
	d.credit(sc)
	a.store.afterRun(dev, d, sc, before, a.now())
	a.store.addSpeed(t)
	rank := a.store.speedRank(dev, t.Day)
	a.store.mu.Unlock()
	a.store.markDirty()
	send(w, http.StatusOK, map[string]any{"status": "accepted", "score": sc.Score, "xp": sc.XP, "ms": sc.Ms, "rank": rank})
}

// addSpeed keeps t if it's the player's best of that day. Call with mu held.
func (s *Store) addSpeed(t SpeedTime) {
	for i := range s.db.Speed {
		if x := &s.db.Speed[i]; x.Device == t.Device && x.Day == t.Day {
			if t.Ms < x.Ms {
				*x = t
			}
			return
		}
	}
	s.db.Speed = append(s.db.Speed, t)
}

// speedTimes is one day's times, fastest first, without banned players. Call with mu held.
func (s *Store) speedTimes(day int) []SpeedTime {
	var out []SpeedTime
	for _, x := range s.db.Speed {
		if d := s.db.Devices[x.Device]; x.Day == day && d != nil && !d.Banned {
			out = append(out, x)
		}
	}
	slices.SortStableFunc(out, func(a, b SpeedTime) int {
		if a.Ms != b.Ms {
			return int(a.Ms - b.Ms)
		}
		return int(a.Time - b.Time)
	})
	return out
}

// speedRank is the player's place on a day's board (0: not on it). Call with mu held.
func (s *Store) speedRank(dev string, day int) int {
	return 1 + slices.IndexFunc(s.speedTimes(day), func(x SpeedTime) bool { return x.Device == dev })
}

// speedDay is GET /v1/speedrun/{day}: the day's fastest, and how many have a time.
func (a *App) speedDay(w http.ResponseWriter, r *http.Request) {
	day, err := strconv.Atoi(r.PathValue("day"))
	if err != nil || day < 1 || day > 1_000_000 {
		fail(w, http.StatusBadRequest, "bad day")
		return
	}
	a.store.mu.Lock()
	times := a.store.speedTimes(day)
	out := []speedView{}
	for _, x := range times[:min(len(times), speedBoard)] {
		d := a.store.db.Devices[x.Device]
		out = append(out, speedView{d.Name, playerLevel(d.XP), x.Ms, x.Bumps, d.publicCode()})
	}
	a.store.mu.Unlock()
	w.Header().Set("Cache-Control", "public, max-age=10")
	send(w, http.StatusOK, map[string]any{"day": day, "players": out, "total": len(times)})
}

// pruneSpeed drops times older than speedKeep days; true if there were any.
func (s *Store) pruneSpeed(now time.Time) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	n, today := len(s.db.Speed), int(now.Unix()/86400)
	s.db.Speed = slices.DeleteFunc(s.db.Speed, func(x SpeedTime) bool { return today-x.Day > speedKeep })
	return len(s.db.Speed) < n
}
