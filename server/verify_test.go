package main

import "testing"

// The board's score must match the one the phone shows after a run, though the run reaches the server ~2s after the
// phone's clock stopped; a forged clock must still be held to the server's.
func TestScoreMatchesPhone(t *testing.T) {
	normal := difficulties["Normal"]
	spec := LevelSpec{N: 5}
	// Phone: 37.4s on a 100s clock leaves 62 whole seconds: (10*10 + 5*25)*1.3 + 62*5 + 150 = 752.
	honest := Replay{Cleared: 10, LastMs: 37_400}
	if s, _ := score(honest, spec, normal, false, 100, 37_400+1700+400); s != 752 {
		t.Fatalf("honest run scored %d on the server, the phone shows 752", s)
	}
	// A clock claiming 1s for a run the server timed at 60s only gets the slack: 43 seconds left, not 99.
	forged := Replay{Cleared: 10, LastMs: 1000}
	if s, _ := score(forged, spec, normal, false, 100, 60_000); s != 657 {
		t.Fatalf("forged clock scored %d, want 657", s)
	}
}
