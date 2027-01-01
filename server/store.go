package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"log"
	"os"
	"path/filepath"
	"slices"
	"sort"
	"strings"
	"sync"
	"time"
)

type Device struct {
	Name      string `json:"name"`
	TokenHash string `json:"tokenHash"` // sha256 of the bearer secret; the secret itself is never stored
	XP        int    `json:"xp"`        // only from verified runs
	Banned    bool   `json:"banned,omitempty"`
	// NameLocked is set when an admin renames a player, so the name the app sends with its next run doesn't undo it.
	NameLocked bool   `json:"nameLocked,omitempty"`
	Created    int64  `json:"created"`
	Seen       int    `json:"seen,omitempty"` // the last day (since 1970, UTC) the app called, to find unused accounts (accounts.go)
	Runs       int    `json:"runs"`
	CleanRuns  int    `json:"cleanRuns,omitempty"`
	Code       string `json:"code,omitempty"` // public friend code: 8 hex digits, upper case
	// EndlessBest is the most cubes in one (non-daily) endless run, counted by the server.
	EndlessBest int      `json:"endlessBest,omitempty"`
	Profile     *Profile `json:"profile,omitempty"` // opt-in public page; nil when off
	// World Cubes this player helped clear (cleared at least one arrow on a cube someone then freed), and ones they freed.
	WorldCubes int `json:"worldCubes,omitempty"`
	WorldWins  int `json:"worldWins,omitempty"`
	// Friends this player added (codes), and players who added them and wait to be added back. See friends.go.
	Friends  []string `json:"friends,omitempty"`
	Requests []string `json:"requests,omitempty"`
	// 1.8 social (social.go): a short bio (hidden after reports, locked by an admin), notes from friends, what this
	// player did lately for their friends' feed, their league week, and invites.
	Bio       string     `json:"bio,omitempty"`
	BioHidden bool       `json:"bioHidden,omitempty"`
	BioLocked bool       `json:"bioLocked,omitempty"`
	Inbox     []Note     `json:"inbox,omitempty"`
	Recent    []Activity `json:"recent,omitempty"`
	Dev       bool       `json:"dev,omitempty"` // Cubit's developer, set from the admin panel: a DEV tag and badge everywhere

	League     *League       `json:"league,omitempty"`
	PrevLeague *League       `json:"prevLeague,omitempty"`
	LastLeague *LeagueResult `json:"lastLeague,omitempty"`
	InvitedBy  string        `json:"invitedBy,omitempty"`
	InviteDone bool          `json:"inviteDone,omitempty"`
	Invited    int           `json:"invited,omitempty"` // players this one brought in who finished a run
	Rewards    int           `json:"rewards,omitempty"` // invite rewards not yet handed to the app
	// The player's club (clubs.go), by code, and when they last joined, left or made one.
	Club   string `json:"club,omitempty"`
	ClubAt int64  `json:"clubAt,omitempty"`
	// When this player published community cubes in the last 24 hours, removed ones included (community.go).
	Published []int64 `json:"published,omitempty"`
}

// publicCode is the friend code to show next to the player on public boards: only when they made their profile
// public. Otherwise "", so codes don't leak to people who could then follow them.
func (d *Device) publicCode() string {
	if d.Profile != nil && d.Profile.Public {
		return d.Code
	}
	return ""
}

// credit books a verified run to its player. Call with the store's mu held.
func (d *Device) credit(sc Score) {
	d.XP += sc.XP
	d.Runs++
	if sc.Difficulty == "Clean" {
		d.CleanRuns++
	}
}

type Score struct {
	RunID      string     `json:"run"`
	Device     string     `json:"device"`
	Score      int        `json:"score"`
	XP         int        `json:"xp"`
	Label      string     `json:"label"`
	Difficulty string     `json:"difficulty"`
	Arrows     int        `json:"arrows"`
	Ms         int64      `json:"ms"`
	Time       int64      `json:"time"`
	Mistakes   int        `json:"mistakes"`
	Size       int        `json:"size"`
	Powerups   []string   `json:"powerups,omitempty"`
	Spec       LevelSpec  `json:"spec"`
	Day        int        `json:"day,omitempty"`     // daily cube runs: days since 1970 (UTC)
	Week       int        `json:"week,omitempty"`    // weekly challenge runs: weeks since 1970
	Moves      [][2]int64 `json:"moves,omitempty"`   // kept so anyone can watch the run back
	TapsKey    string     `json:"tapsKey,omitempty"` // in place of Moves on a run nobody can open any more (thinMoves)
}

// Held is a valid run that looked automated; it earns nothing until an admin approves it.
type Held struct {
	Score   Score      `json:"score"`
	Reasons []string   `json:"reasons"`
	Endless string     `json:"endless,omitempty"` // the endless run this cube belongs to
	Speed   *SpeedTime `json:"speed,omitempty"`   // a speedrun's time, for its board if it is approved
	// What the totals need to count the run as a win if it is approved (it isn't counted while it waits).
	Mode  string `json:"mode,omitempty"`
	App   string `json:"app,omitempty"`
	Level int    `json:"level,omitempty"`
}

type DB struct {
	Devices map[string]*Device `json:"devices"`
	// SeenSince is the day Device.Seen started to be kept: for a player without one, the year of no use starts there.
	SeenSince int     `json:"seenSince,omitempty"`
	Scores    []Score `json:"scores"` // sorted by score, best first
	Held      []Held  `json:"held"`
	// Open endless runs by id, and each player's best daily endless run per day.
	Open         map[string]*Run        `json:"open,omitempty"` // runs in play when the server last stopped (main.go)
	Endless      map[string]*EndlessRun `json:"endless,omitempty"`
	EndlessDaily []EndlessScore         `json:"endlessDaily,omitempty"`
	Speed        []SpeedTime            `json:"speed,omitempty"` // each player's best speedrun per day (speedrun.go)
	World        *World                 `json:"world,omitempty"` // the shared World Cube
	// WorldCounted: World Cubes won before players' counts existed (1.7.2) have been credited to their winners.
	WorldCounted bool                      `json:"worldCounted,omitempty"`
	Reports      []Report                  `json:"reports,omitempty"`     // reported bios (social.go)
	LeagueSlots  map[string]*leagueSlot    `json:"leagueSlots,omitempty"` // "week:tier" → the group being filled
	Clubs        map[string]*Club          `json:"clubs,omitempty"`       // by join code (clubs.go)
	Cubes        map[string]*CommunityCube `json:"cubes,omitempty"`       // community cubes by id (community.go)
	Settings     *Settings                 `json:"settings,omitempty"`    // the admin panel's switches (community.go)
	Crashes      []Crash                   `json:"crashes,omitempty"`     // anonymous crash reports from the app (crash.go)
	Voices       *Voices                   `json:"voices,omitempty"`      // feedback, answers and polls (feedback.go)
	Testers      []Tester                  `json:"testers,omitempty"`     // Google Play test volunteers from the website (testers.go)
	Stats        map[int]*DayStats         `json:"stats,omitempty"`       // anonymous totals per UTC day (analytics.go)
}

const maxScores = 5000

const (
	maxHeld       = 1000 // runs waiting for review, everyone's together
	heldPerDevice = 10   // and of one player's: another one takes the place of their oldest
	movesPerRest  = 20   // runs of one player that keep their taps, on top of the ones a board or profile can show
	saveEvery     = 3 * time.Second
)

type Store struct {
	mu    sync.Mutex
	db    DB
	file  string
	dirty chan struct{}
	// One save at a time: the last one, on shutdown, may meet one the saver has already begun.
	saving sync.Mutex
	// Who started a run today, so a day's players are counted once (analytics.go). In memory only: never saved.
	seenDay      int
	seen         map[string]bool
	statsChanged bool
	// Distinct crashes that first came in today (crash.go). In memory only too.
	crashDay, crashNew int
}

func openStore(file string) (*Store, error) {
	s := &Store{file: file, dirty: make(chan struct{}, 1), db: DB{Devices: map[string]*Device{}}}
	raw, err := os.ReadFile(file)
	if errors.Is(err, fs.ErrNotExist) {
		s.db.WorldCounted = true // a new board counts World Cubes from the start: nothing to credit later
		return s, nil
	}
	if err != nil {
		return nil, err
	}
	// Refuse to start on a corrupt file rather than overwrite it with an empty board.
	if err := json.Unmarshal(raw, &s.db); err != nil {
		return nil, err
	}
	if s.db.Devices == nil {
		s.db.Devices = map[string]*Device{}
	}
	if !s.db.WorldCounted {
		// Cubes freed before 1.7.2 counted nobody. Their winners are known (who else helped isn't), so credit them once.
		if s.db.World != nil {
			for _, w := range s.db.World.History {
				if d := s.db.Devices[s.byCode(w.Code)]; d != nil {
					d.WorldWins++
					d.WorldCubes++
				}
			}
		}
		s.db.WorldCounted = true
		s.markDirty()
	}
	if s.db.SeenSince == 0 {
		s.db.SeenSince = int(time.Now().Unix() / 86400)
		s.markDirty()
	}
	for id, d := range s.db.Devices {
		if d.Code == "" { // players from before friend codes
			d.Code = s.newCode()
			s.markDirty() // save them now: a restart before the next write would hand out different codes
		}
		if offensive(d.Name) { // names from before the filter, or that a longer list now catches
			log.Printf("renamed %s: %q is not allowed on the board", id, d.Name)
			d.Name = "Player"
			s.markDirty()
		}
	}
	return s, nil
}

func (s *Store) markDirty() {
	select {
	case s.dirty <- struct{}{}:
	default:
	}
}

// takeOpen hands over the runs that were in play when the server last stopped, and takes them out of the file.
func (s *Store) takeOpen() map[string]*Run {
	s.mu.Lock()
	open := s.db.Open
	s.db.Open = nil
	s.mu.Unlock()
	if open == nil {
		return map[string]*Run{}
	}
	for id, r := range open {
		if r == nil {
			delete(open, id)
		}
	}
	s.markDirty()
	return open
}

// saver batches writes so a burst of submissions costs one disk write. Every save writes the whole database, so under
// steady traffic they start at least saveEvery apart; after a quiet spell a change is on disk within 300ms. Shutdown
// doesn't wait for it: main saves once more itself.
func (s *Store) saver() {
	var last time.Time
	for range s.dirty {
		time.Sleep(max(300*time.Millisecond, saveEvery-time.Since(last)))
		last = time.Now()
		if err := s.save(); err != nil {
			log.Println("save failed:", err)
		}
	}
}

// backups copies the database to backups/cubit-db-YYYY-MM-DD.json once a day and keeps the last 14.
func (s *Store) backups() {
	for {
		if err := s.backupOnce(time.Now().UTC().Format("2006-01-02")); err != nil {
			log.Println("backup failed:", err)
		}
		time.Sleep(time.Hour)
	}
}

func (s *Store) backupOnce(day string) error {
	if err := os.MkdirAll("backups", 0o700); err != nil {
		return err
	}
	name := "backups/cubit-db-" + day + ".json"
	if _, err := os.Stat(name); err == nil {
		return nil // today's copy exists
	}
	s.mu.Lock()
	b, err := json.Marshal(s.db)
	s.mu.Unlock()
	if err != nil {
		return err
	}
	if err := os.WriteFile(name, b, 0o600); err != nil {
		return err
	}
	old, _ := filepath.Glob("backups/cubit-db-*.json")
	sort.Strings(old)
	for len(old) > 14 {
		os.Remove(old[0])
		old = old[1:]
	}
	return nil
}

// save writes a temp file, fsyncs it, keeps the previous file as .bak, then atomically renames into place.
func (s *Store) save() error {
	s.saving.Lock()
	defer s.saving.Unlock()
	s.mu.Lock()
	b, err := json.Marshal(s.db)
	s.mu.Unlock()
	if err != nil {
		return err
	}
	tmp := s.file + ".tmp"
	f, err := os.OpenFile(tmp, os.O_WRONLY|os.O_CREATE|os.O_TRUNC, 0o600)
	if err != nil {
		return err
	}
	if _, err = f.Write(b); err == nil {
		err = f.Sync()
	}
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		return err
	}
	// Hard-link the old file as .bak, then rename over it: the database path never goes missing, so a crash here
	// can't make the next start see no file and begin (and save) an empty board over the backup.
	_ = os.Remove(s.file + ".bak")
	_ = os.Link(s.file, s.file+".bak")
	return os.Rename(tmp, s.file)
}

// hold keeps a run for review. A player over their share loses their own oldest held run, and when the whole list is
// full the player with the most runs in it does, so nobody can crowd out the others' runs. Call with mu held.
func (s *Store) hold(h Held) {
	count := map[string]int{}
	most := h.Score.Device
	for _, x := range s.db.Held {
		if count[x.Score.Device]++; count[x.Score.Device] > count[most] {
			most = x.Score.Device
		}
	}
	for me := h.Score.Device; count[me] >= heldPerDevice; count[me]-- {
		s.dropOldestHeld(me)
	}
	if len(s.db.Held) >= maxHeld {
		if count[most] <= 1 {
			return // a thousand players with one run each: no room, and nobody who has more than their share
		}
		s.dropOldestHeld(most)
	}
	s.db.Held = append(s.db.Held, h)
}

// dropOldestHeld takes out the player's first held run. Call with mu held.
func (s *Store) dropOldestHeld(device string) {
	if i := slices.IndexFunc(s.db.Held, func(h Held) bool { return h.Score.Device == device }); i >= 0 {
		s.db.Held = slices.Delete(s.db.Held, i, i+1)
	}
}

// tapsKey is a run's taps as a short hash, kept in place of taps that thinMoves drops.
func tapsKey(moves [][2]int64) string {
	h := sha256.New()
	for _, m := range moves {
		fmt.Fprintf(h, "%d.%d~", m[0], m[1])
	}
	return hex.EncodeToString(h.Sum(nil)[:16])
}

// copyOf finds another player's run on the same cube with exactly these taps at exactly these milliseconds, and
// returns its id or "". Replays are public (except of held runs, which aren't looked at here), so that is one sent in
// again, not a second player as fast. The cube is its size, arrow length and seed: the same taps may also clear it
// without its special arrows, or outside Nightmare. A single tap can match by chance, so it doesn't count. Call with
// mu held.
func (s *Store) copyOf(device string, spec LevelSpec, moves [][2]int64) string {
	if len(moves) < 2 {
		return ""
	}
	key := tapsKey(moves)
	for i := range s.db.Scores {
		sc := &s.db.Scores[i]
		if sc.Device != device && sc.Spec.N == spec.N && sc.Spec.MaxLen == spec.MaxLen && sc.Spec.Seed == spec.Seed &&
			(sc.TapsKey == key || slices.Equal(sc.Moves, moves)) {
			return sc.RunID
		}
	}
	return ""
}

// addScore must be called with mu held.
func (s *Store) addScore(sc Score) int {
	i := sort.Search(len(s.db.Scores), func(i int) bool { return s.db.Scores[i].Score < sc.Score })
	s.db.Scores = append(s.db.Scores, Score{})
	copy(s.db.Scores[i+1:], s.db.Scores[i:])
	s.db.Scores[i] = sc
	s.thinMoves(sc.Device)
	if len(s.db.Scores) > maxScores {
		s.trimScores()
	}
	return s.rankOf(sc.Device)
}

// needed marks the runs somebody can still see: each player's best 5, and their best of every day and week.
// Call with mu held.
func (s *Store) needed() []bool {
	type dk struct {
		dev  string
		k, v int
	}
	count := map[string]int{}
	best := map[dk]bool{}
	keep := make([]bool, len(s.db.Scores))
	for i, sc := range s.db.Scores { // best first, so the first seen is the best
		count[sc.Device]++
		if count[sc.Device] <= 5 {
			keep[i] = true
		}
		if sc.Day > 0 && !best[dk{sc.Device, 1, sc.Day}] {
			best[dk{sc.Device, 1, sc.Day}], keep[i] = true, true
		}
		if sc.Week > 0 && !best[dk{sc.Device, 2, sc.Week}] {
			best[dk{sc.Device, 2, sc.Week}], keep[i] = true, true
		}
	}
	return keep
}

// thinMoves drops the taps, by far the biggest part of a run, from a player's lowest runs once movesPerRest runs that
// no board or profile shows still have theirs. The runs themselves stay. Call with mu held.
func (s *Store) thinMoves(device string) {
	with := 0
	for i := range s.db.Scores {
		if s.db.Scores[i].Device == device && s.db.Scores[i].Moves != nil {
			with++
		}
	}
	if with <= movesPerRest {
		return
	}
	rest := 0
	for i, keep := range s.needed() {
		sc := &s.db.Scores[i]
		if keep || sc.Device != device || sc.Moves == nil {
			continue
		}
		if rest++; rest > movesPerRest {
			sc.TapsKey, sc.Moves = tapsKey(sc.Moves), nil
		}
	}
}

// trimScores brings the run list back to maxScores by dropping the lowest runs nobody needs: a player's runs beyond
// their best 5, that are neither their best of the day nor of the week. Plain "keep the top 5000" let busy players
// push everyone else's only run off the board, so a slower player had no rank at all. Every player's best, their
// profile's top 5 and the daily and weekly boards stay; if that alone is more than maxScores, the list is longer.
// Call with mu held.
func (s *Store) trimScores() {
	keep := s.needed()
	drop := make([]bool, len(keep))
	extra := len(s.db.Scores) - maxScores
	for i := len(keep) - 1; i >= 0 && extra > 0; i-- { // lowest first
		if !keep[i] {
			drop[i] = true
			extra--
		}
	}
	out := s.db.Scores[:0]
	for i, sc := range s.db.Scores {
		if !drop[i] {
			out = append(out, sc)
		}
	}
	s.db.Scores = out
}

// rankOf is the player's position on the public board, which lists one best run per player, so a run that
// doesn't beat the player's best still reports where they stand. 0 if they aren't on it. Call with mu held.
func (s *Store) rankOf(device string) int {
	seen := map[string]bool{}
	rank := 0
	for _, sc := range s.db.Scores {
		d := s.db.Devices[sc.Device]
		if d == nil || d.Banned || seen[sc.Device] {
			continue
		}
		seen[sc.Device] = true
		rank++
		if sc.Device == device {
			return rank
		}
	}
	return 0
}

type publicPlayer struct {
	Name      string `json:"name"`
	Level     int    `json:"level"`
	XP        int    `json:"xp"`
	CleanRuns int    `json:"cleanRuns"`
	Code      string `json:"code,omitempty"` // only for players with a public profile, so the app can open it
	Dev       bool   `json:"dev,omitempty"`  // Cubit's developer: the app shows a DEV tag
}

type publicScore struct {
	Run        string   `json:"run"`
	Name       string   `json:"name"`
	Level      int      `json:"level"`
	Score      int      `json:"score"`
	Label      string   `json:"label"`
	Difficulty string   `json:"difficulty"`
	Time       int64    `json:"time"`
	Arrows     int      `json:"arrows"`
	Ms         int64    `json:"ms"`
	Mistakes   int      `json:"mistakes"`
	Size       int      `json:"size"`
	Powerups   []string `json:"powerups"`
	Code       string   `json:"code,omitempty"` // the player's, only when their profile is public
	Dev        bool     `json:"dev,omitempty"`
}

// board is the public view: no device ids, banned players hidden, one best run per player.
func (s *Store) board() map[string]any {
	s.mu.Lock()
	defer s.mu.Unlock()
	players := []publicPlayer{}
	for _, d := range s.db.Devices {
		if !d.Banned && d.XP > 0 {
			players = append(players, publicPlayer{d.Name, playerLevel(d.XP), d.XP, d.CleanRuns, d.publicCode(), d.Dev})
		}
	}
	total := len(players) // everyone with a verified run, not just the 50 listed
	sort.Slice(players, func(i, j int) bool { return players[i].XP > players[j].XP })
	if len(players) > 50 {
		players = players[:50]
	}
	scores := []publicScore{}
	seen := map[string]bool{}
	for _, sc := range s.db.Scores {
		d := s.db.Devices[sc.Device]
		if d == nil || d.Banned || seen[sc.Device] {
			continue
		}
		seen[sc.Device] = true
		pu := sc.Powerups
		if pu == nil {
			pu = []string{}
		}
		scores = append(scores, publicScore{sc.RunID, d.Name, playerLevel(d.XP), sc.Score, sc.Label, sc.Difficulty, sc.Time, sc.Arrows, sc.Ms, sc.Mistakes, sc.Size, pu, d.publicCode(), d.Dev})
		if len(scores) == 50 {
			break
		}
	}
	return map[string]any{"players": players, "scores": scores, "total": total}
}

// ranked counts the players the board counts: not banned, with XP from at least one verified run. Call with mu held.
func (s *Store) ranked() int {
	n := 0
	for _, d := range s.db.Devices {
		if !d.Banned && d.XP > 0 {
			n++
		}
	}
	return n
}

// daily is one day's board: best run per player on that day's cube, banned players hidden.
func (s *Store) daily(day int) []publicScore {
	return s.boardWhere(func(sc Score) bool { return sc.Day == day })
}

// weekly is one week's challenge board.
func (s *Store) weekly(week int) []publicScore {
	return s.boardWhere(func(sc Score) bool { return sc.Week == week })
}

// boardWhere is the best run per player among the matching scores (already sorted best first), top 50.
func (s *Store) boardWhere(match func(Score) bool) []publicScore {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := []publicScore{}
	seen := map[string]bool{}
	for _, sc := range s.db.Scores {
		d := s.db.Devices[sc.Device]
		if !match(sc) || d == nil || d.Banned || seen[sc.Device] {
			continue
		}
		seen[sc.Device] = true
		pu := sc.Powerups
		if pu == nil {
			pu = []string{}
		}
		out = append(out, publicScore{sc.RunID, d.Name, playerLevel(d.XP), sc.Score, sc.Label, sc.Difficulty, sc.Time, sc.Arrows, sc.Ms, sc.Mistakes, sc.Size, pu, d.publicCode(), d.Dev})
		if len(out) == 50 {
			break
		}
	}
	return out
}

// replayOf returns a board run's cube and taps, or nil. Banned players' runs stay hidden.
func (s *Store) replayOf(run string) map[string]any {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, sc := range s.db.Scores {
		if sc.RunID != run {
			continue
		}
		if d := s.db.Devices[sc.Device]; d == nil || d.Banned || sc.Moves == nil {
			return nil
		}
		return map[string]any{"n": sc.Spec.N, "maxLen": sc.Spec.MaxLen, "seed": sc.Spec.Seed, "lap": sc.Spec.Lap, "special": sc.Spec.Special, "noLocks": sc.Spec.NoLocks, "hydra": sc.Spec.Hydra, "moves": sc.Moves,
			"all": strings.HasSuffix(sc.Label, "· full clear")} // full clear: the pink arrow leaves last
	}
	return nil
}

// newCode is an unused friend code. Call with mu held (or before the store is shared).
func (s *Store) newCode() string {
	for {
		c := strings.ToUpper(randID(4))
		if s.byCode(c) == "" {
			return c
		}
	}
}

// byCode finds a device id by friend code, or "". Call with mu held.
// shortcut: a linear scan over devices, fine for thousands of players; add a code index if the board grows past that.
func (s *Store) byCode(code string) string {
	for id, d := range s.db.Devices {
		if d.Code == code {
			return id
		}
	}
	return ""
}

type friendView struct {
	Code      string       `json:"code"`
	Name      string       `json:"name"`
	Level     int          `json:"level"`
	XP        int          `json:"xp"`
	CleanRuns int          `json:"cleanRuns"`
	Best      *publicScore `json:"best"`
	Public    bool         `json:"public,omitempty"` // has a public profile to open
	Bio       string       `json:"bio,omitempty"`
	Dev       bool         `json:"dev,omitempty"`
}

// friends is the public view of the players behind these codes (unknown and banned ones left out), each with their
// best run. It shows no more than the public board would.
// friends also says how many of the codes belong to nobody: what someone trying codes sends, and a real list hardly ever.
func (s *Store) friends(codes []string) (out []friendView, unknown int) {
	s.mu.Lock()
	defer s.mu.Unlock()
	out = []friendView{}
	// One pass over the players and one over the board (best first), not one of each per friend.
	ids, best := map[string]string{}, map[string]*Score{}
	for _, c := range codes {
		ids[c] = ""
	}
	for id, d := range s.db.Devices {
		if _, ok := ids[d.Code]; ok {
			ids[d.Code] = id
		}
	}
	for _, id := range ids {
		if id == "" {
			unknown++
		}
		best[id] = nil
	}
	for i := range s.db.Scores {
		if b, ok := best[s.db.Scores[i].Device]; ok && b == nil {
			best[s.db.Scores[i].Device] = &s.db.Scores[i]
		}
	}
	seen := map[string]bool{}
	for _, c := range codes {
		id := ids[c]
		d := s.db.Devices[id]
		if d == nil || d.Banned || seen[id] {
			continue
		}
		seen[id] = true
		f := friendView{Code: c, Name: d.Name, Level: playerLevel(d.XP), XP: d.XP, CleanRuns: d.CleanRuns, Public: d.publicCode() != "", Bio: d.publicBio(), Dev: d.Dev}
		if sc := best[id]; sc != nil {
			pu := sc.Powerups
			if pu == nil {
				pu = []string{}
			}
			f.Best = &publicScore{sc.RunID, d.Name, f.Level, sc.Score, sc.Label, sc.Difficulty, sc.Time, sc.Arrows, sc.Ms, sc.Mistakes, sc.Size, pu, d.publicCode(), d.Dev}
		}
		out = append(out, f)
	}
	return out, unknown
}

// playerLevel mirrors playerLevel() in Prefs.kt.
func playerLevel(xp int) int {
	k := 1
	for xp >= 100+60*(k-1) {
		xp -= 100 + 60*(k-1)
		k++
	}
	return k
}
