package main

import (
	"crypto/rand"
	"encoding/hex"
	"fmt"
	"maps"
	"net/http"
	"regexp"
	"slices"
	"sort"
	"strings"
	"time"
	"unicode/utf8"
)

// What players tell us: messages from the app's Send feedback page, the answer to "How's Cubit so far?", how hard an
// early level felt, and votes in the poll. None of it carries a token, friend code or name, so it can't be tied to a
// player unless they write a contact into a message themselves. Answers and votes are only counted. Anyone can send
// these, so everything has a cap: per address, per day and in all.
//
// Also here: what the app's Support page shows (the server's cost, and supporters who agreed to be named).

const (
	maxFeedback     = 1000
	newFeedback     = 100 // messages a day, from everyone together
	feedbackKeep    = 365 * 24 * time.Hour
	maxFeedbackText = 1000 // characters
	maxContact      = 100
	voteLevels      = 12 // the levels the app asks about
	maxMoodApps     = 40
	pollsKept       = 12
	maxSupporters   = 300
	habitWeeks      = 26
)

type Feedback struct {
	ID      string `json:"id"`
	Kind    string `json:"kind"` // bug, idea or other
	Text    string `json:"text"`
	Contact string `json:"contact,omitempty"`
	Version string `json:"version"`
	Android int    `json:"android,omitempty"`
	Model   string `json:"model,omitempty"`
	Lang    string `json:"lang,omitempty"`
	At      int64  `json:"at"`
}

type Poll struct {
	ID       string   `json:"id"`
	Question string   `json:"question"`
	Options  []string `json:"options"`
	Votes    []int    `json:"votes"`
	Started  int64    `json:"started"`
	Ended    int64    `json:"ended,omitempty"`
}

// Support is what the app's Support page says beyond its own text. Set on the admin page.
type Support struct {
	Cost       string   `json:"cost,omitempty"`    // the server's cost a month, as written: "12 €"
	Coffees    int      `json:"coffees,omitempty"` // how many coffees cover it
	Supporters []string `json:"supporters,omitempty"`
}

// Voices is everything of this file that is saved.
type Voices struct {
	Feedback []Feedback         `json:"feedback,omitempty"`
	Moods    map[string]*[3]int `json:"moods,omitempty"`  // by app version: love it, it's OK, not for me
	Levels   map[int]*[2][3]int `json:"levels,omitempty"` // by level: after a loss and after a win; too easy, just right, too hard
	Polls    []Poll             `json:"polls,omitempty"`  // newest last; the last one is open unless it has ended
	Support  Support            `json:"support"`
	Habits   map[string]*Habit  `json:"habits,omitempty"` // by ISO week ("2027-W01"): which parts of the app are switched off
}

// Habit is one week's count of which optional parts of the app are switched off, which were tried, and how arrows leave.
// An app reports once a week at most, without a token, so this is a number of phones and nothing about any one of them.
type Habit struct {
	Phones int            `json:"phones"`
	Off    map[string]int `json:"off,omitempty"`
	Tried  map[string]int `json:"tried,omitempty"`
	Exit   map[string]int `json:"exit,omitempty"`
}

// What an app may report. Mirrors Habits in the app's Fun.kt; anything else is refused, so nobody can fill the file.
var (
	habitParts = []string{"story", "bosses", "title", "loading", "news", "moods", "badges", "seasons"}
	habitTried = []string{"fun", "shapes", "boss"} // opened the Fun page, won on a shape, met a boss
	habitExits = []string{"slide", "train", "plane", "sparks"}
)

// voices is the saved part, made on first use. Call with mu held.
func (s *Store) voices() *Voices {
	if s.db.Voices == nil {
		s.db.Voices = &Voices{}
	}
	return s.db.Voices
}

// pruneFeedback drops messages older than a year, as the privacy policy promises. Says whether it dropped any.
func (s *Store) pruneFeedback(now time.Time) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.db.Voices == nil {
		return false
	}
	kept := []Feedback{}
	for _, f := range s.db.Voices.Feedback {
		if now.Sub(time.Unix(f.At, 0)) < feedbackKeep {
			kept = append(kept, f)
		}
	}
	dropped := len(kept) < len(s.db.Voices.Feedback)
	s.db.Voices.Feedback = kept
	return dropped
}

func (p *Poll) open() bool { return p.Ended == 0 }

func (v *Voices) poll() *Poll {
	if n := len(v.Polls); n > 0 && v.Polls[n-1].open() {
		return &v.Polls[n-1]
	}
	return nil
}

var versionRx = regexp.MustCompile(`^\d{1,3}(\.\d{1,3}){1,3}$`)

// tidy trims s, drops control characters but line breaks, and cuts it to n characters.
func tidy(s string, n int) string {
	s = strings.Map(func(r rune) rune {
		if r < ' ' && r != '\n' || r == 0x7f || r == utf8.RuneError {
			return -1
		}
		return r
	}, strings.ToValidUTF8(s, ""))
	s = strings.TrimSpace(s)
	if r := []rune(s); len(r) > n {
		s = strings.TrimSpace(string(r[:n]))
	}
	return s
}

func newID() string {
	b := make([]byte, 6)
	rand.Read(b)
	return hex.EncodeToString(b)
}

// voiceAllowed limits one address and everyone together. The app shows its own words for a 429.
func (a *App) voiceAllowed(w http.ResponseWriter, r *http.Request, what string, burst, perMin float64) bool {
	ip, _ := a.clientIP(r)
	if !a.limits.allow(what+":"+ipKey(ip), burst, perMin) || !a.limits.allow(what+":*", 120, 60) {
		fail(w, http.StatusTooManyRequests, "slow down")
		return false
	}
	return true
}

// POST /v1/feedback {kind, text, contact, version, android, model, lang}
func (a *App) sendFeedback(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Kind    string `json:"kind"`
		Text    string `json:"text"`
		Contact string `json:"contact"`
		Version string `json:"version"`
		Android int    `json:"android"`
		Model   string `json:"model"`
		Lang    string `json:"lang"`
	}
	if !decode(w, r, 16<<10, &in) {
		return
	}
	text := tidy(in.Text, maxFeedbackText)
	if text == "" || in.Kind != "bug" && in.Kind != "idea" && in.Kind != "other" || in.Android < 0 || in.Android > 100 || !versionRx.MatchString(in.Version) {
		fail(w, http.StatusBadRequest, "bad feedback")
		return
	}
	if !a.voiceAllowed(w, r, "feedback", 5, 1.0/20) {
		return
	}
	now := a.now()
	f := Feedback{ID: newID(), Kind: in.Kind, Text: text, Contact: tidy(in.Contact, maxContact), Version: in.Version, Android: in.Android,
		Model: tidy(in.Model, 60), Lang: tidy(in.Lang, 8), At: now.Unix()}
	a.store.mu.Lock()
	v := a.store.voices()
	today := 0
	for _, x := range v.Feedback {
		if x.At/86400 == f.At/86400 {
			today++
		}
	}
	// Full means unread: turning a new one away is better than losing an old one, and the player is told.
	if today >= newFeedback || len(v.Feedback) >= maxFeedback {
		a.store.mu.Unlock()
		fail(w, http.StatusTooManyRequests, "the inbox is full, try again tomorrow")
		return
	}
	v.Feedback = append(v.Feedback, f)
	a.store.mu.Unlock()
	a.store.markDirty()
	// Only that there is one: the message itself stays on this server.
	a.notifyAdmin("New feedback (" + f.Kind + ") from Cubit " + f.Version + ": see the admin page")
	send(w, http.StatusOK, map[string]bool{"ok": true})
}

// POST /v1/mood {mood 1-3, version}
func (a *App) sendMood(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Mood    int    `json:"mood"`
		Version string `json:"version"`
	}
	if !decode(w, r, 1<<10, &in) {
		return
	}
	if in.Mood < 1 || in.Mood > 3 || !versionRx.MatchString(in.Version) {
		fail(w, http.StatusBadRequest, "bad answer")
		return
	}
	if !a.voiceAllowed(w, r, "mood", 3, 1.0/60) {
		return
	}
	a.store.mu.Lock()
	v := a.store.voices()
	if v.Moods == nil {
		v.Moods = map[string]*[3]int{}
	}
	key := in.Version
	if v.Moods[key] == nil && len(v.Moods) >= maxMoodApps {
		key = "other"
	}
	if v.Moods[key] == nil {
		v.Moods[key] = &[3]int{}
	}
	v.Moods[key][in.Mood-1]++
	a.store.mu.Unlock()
	a.store.markDirty()
	send(w, http.StatusOK, map[string]bool{"ok": true})
}

// POST /v1/levelvote {level, vote 1-3, won}
func (a *App) sendLevelVote(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Level int  `json:"level"`
		Vote  int  `json:"vote"`
		Won   bool `json:"won"`
	}
	if !decode(w, r, 1<<10, &in) {
		return
	}
	if in.Level < 1 || in.Level > voteLevels || in.Vote < 1 || in.Vote > 3 {
		fail(w, http.StatusBadRequest, "bad vote")
		return
	}
	if !a.voiceAllowed(w, r, "levelvote", 6, 1.0/30) {
		return
	}
	a.store.mu.Lock()
	v := a.store.voices()
	if v.Levels == nil {
		v.Levels = map[int]*[2][3]int{}
	}
	if v.Levels[in.Level] == nil {
		v.Levels[in.Level] = &[2][3]int{}
	}
	won := 0
	if in.Won {
		won = 1
	}
	v.Levels[in.Level][won][in.Vote-1]++
	a.store.mu.Unlock()
	a.store.markDirty()
	send(w, http.StatusOK, map[string]bool{"ok": true})
}

// POST /v1/poll {poll, choice from 0}. The app remembers which poll it answered.
func (a *App) votePoll(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Poll   string `json:"poll"`
		Choice int    `json:"choice"`
	}
	if !decode(w, r, 1<<10, &in) {
		return
	}
	if !a.voiceAllowed(w, r, "poll", 3, 1.0/60) {
		return
	}
	a.store.mu.Lock()
	p := a.store.voices().poll()
	if p == nil || p.ID != in.Poll {
		a.store.mu.Unlock()
		fail(w, http.StatusNotFound, "that poll is over")
		return
	}
	if in.Choice < 0 || in.Choice >= len(p.Options) {
		a.store.mu.Unlock()
		fail(w, http.StatusBadRequest, "bad choice")
		return
	}
	p.Votes[in.Choice]++
	a.store.mu.Unlock()
	a.store.markDirty()
	send(w, http.StatusOK, map[string]bool{"ok": true})
}

// GET /v1/news: the open poll without its votes, and what the Support page shows.
func (a *App) news(w http.ResponseWriter, r *http.Request) {
	a.store.mu.Lock()
	out := map[string]any{"support": Support{}}
	if v := a.store.db.Voices; v != nil {
		s := v.Support
		s.Supporters = append([]string{}, s.Supporters...)
		out["support"] = s
		if p := v.poll(); p != nil {
			out["poll"] = map[string]any{"id": p.ID, "question": p.Question, "options": append([]string{}, p.Options...)}
		}
	}
	a.store.mu.Unlock()
	send(w, http.StatusOK, out)
}

// GET /v1/admin/feedback: everything, messages newest first.
func (a *App) adminFeedback(w http.ResponseWriter, r *http.Request) {
	a.store.mu.Lock()
	defer a.store.mu.Unlock()
	v := a.store.voices()
	list := append([]Feedback{}, v.Feedback...)
	sort.SliceStable(list, func(i, j int) bool { return list[i].At > list[j].At })
	moods, levels, polls := v.Moods, v.Levels, v.Polls
	if moods == nil {
		moods = map[string]*[3]int{}
	}
	if levels == nil {
		levels = map[int]*[2][3]int{}
	}
	if polls == nil {
		polls = []Poll{}
	}
	habits := v.Habits
	if habits == nil {
		habits = map[string]*Habit{}
	}
	send(w, http.StatusOK, map[string]any{"feedback": list, "moods": moods, "levels": levels, "polls": polls, "support": v.Support, "habits": habits, "max": maxFeedback})
}

// DELETE /v1/admin/feedback/{id}: a message that has been dealt with.
func (a *App) adminDropFeedback(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	a.store.mu.Lock()
	v := a.store.voices()
	kept := []Feedback{}
	for _, f := range v.Feedback {
		if f.ID != id {
			kept = append(kept, f)
		}
	}
	found := len(kept) < len(v.Feedback)
	v.Feedback = kept
	a.store.mu.Unlock()
	if !found {
		fail(w, http.StatusNotFound, "no such message")
		return
	}
	a.store.markDirty()
	send(w, http.StatusOK, map[string]bool{"ok": true})
}

// POST /v1/admin/poll {question, options}: opens a poll and ends the one before. With no question it only ends that one.
func (a *App) adminPoll(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Question string   `json:"question"`
		Options  []string `json:"options"`
	}
	if !decode(w, r, 4<<10, &in) {
		return
	}
	q := tidy(in.Question, 120)
	opts := []string{}
	for _, o := range in.Options {
		if o = tidy(o, 60); o != "" {
			opts = append(opts, o)
		}
	}
	if q != "" && (len(opts) < 2 || len(opts) > 4) {
		fail(w, http.StatusBadRequest, "a poll has 2 to 4 choices")
		return
	}
	now := a.now().Unix()
	a.store.mu.Lock()
	v := a.store.voices()
	if p := v.poll(); p != nil {
		p.Ended = now
	}
	if q != "" {
		v.Polls = append(v.Polls, Poll{ID: newID(), Question: q, Options: opts, Votes: make([]int, len(opts)), Started: now})
		if n := len(v.Polls); n > pollsKept {
			v.Polls = append([]Poll{}, v.Polls[n-pollsKept:]...)
		}
	}
	a.store.mu.Unlock()
	a.store.markDirty()
	send(w, http.StatusOK, map[string]bool{"ok": true})
}

// POST /v1/admin/support {cost, coffees, supporters}
func (a *App) adminSupport(w http.ResponseWriter, r *http.Request) {
	var in Support
	if !decode(w, r, 32<<10, &in) {
		return
	}
	if in.Coffees < 0 || in.Coffees > 1000 || len(in.Supporters) > maxSupporters {
		fail(w, http.StatusBadRequest, "0 to 1000 coffees and at most 300 names")
		return
	}
	s := Support{Cost: tidy(in.Cost, 20), Coffees: in.Coffees}
	for _, n := range in.Supporters {
		if n = tidy(strings.ReplaceAll(n, "\n", " "), 40); n != "" {
			s.Supporters = append(s.Supporters, n)
		}
	}
	a.store.mu.Lock()
	a.store.voices().Support = s
	a.store.mu.Unlock()
	a.store.markDirty()
	send(w, http.StatusOK, map[string]bool{"ok": true})
}

// known says whether every one of xs is in all, once at most.
func known(xs, all []string) bool {
	seen := map[string]bool{}
	for _, x := range xs {
		if seen[x] || !slices.Contains(all, x) {
			return false
		}
		seen[x] = true
	}
	return true
}

// POST /v1/habits {off, tried, exit}
func (a *App) sendHabits(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Off   []string `json:"off"`
		Tried []string `json:"tried"`
		Exit  string   `json:"exit"`
	}
	if !decode(w, r, 1024, &in) {
		return
	}
	if !known(in.Off, habitParts) || !known(in.Tried, habitTried) || !slices.Contains(habitExits, in.Exit) {
		fail(w, http.StatusBadRequest, "bad report")
		return
	}
	if !a.voiceAllowed(w, r, "habits", 5, 1.0/20) {
		return
	}
	y, wk := a.now().UTC().ISOWeek()
	week := fmt.Sprintf("%d-W%02d", y, wk)
	a.store.mu.Lock()
	v := a.store.voices()
	if v.Habits == nil {
		v.Habits = map[string]*Habit{}
	}
	h := v.Habits[week]
	if h == nil {
		h = &Habit{Off: map[string]int{}, Tried: map[string]int{}, Exit: map[string]int{}}
		v.Habits[week] = h
		weeks := slices.Sorted(maps.Keys(v.Habits))
		for len(weeks) > habitWeeks {
			delete(v.Habits, weeks[0])
			weeks = weeks[1:]
		}
	}
	// A saved week with nothing in one of these comes back without it.
	for _, m := range []*map[string]int{&h.Off, &h.Tried, &h.Exit} {
		if *m == nil {
			*m = map[string]int{}
		}
	}
	h.Phones++
	for _, x := range in.Off {
		h.Off[x]++
	}
	for _, x := range in.Tried {
		h.Tried[x]++
	}
	h.Exit[in.Exit]++
	a.store.mu.Unlock()
	a.store.markDirty()
	send(w, http.StatusOK, map[string]bool{"ok": true})
}
