package com.cubit.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JourneyTest {
    @Test fun everyFifthLevelIsAStation() {
        assertNull(Line.arrival(1)); assertNull(Line.arrival(4)); assertNull(Line.arrival(0))
        assertEquals("Harbour", Line.arrival(5)!!.name)
        assertEquals(2, Line.arrival(10)!!.index)
        assertEquals(20, Line.station(4).level)
    }

    @Test fun theNextStationIsTheOneAhead() {
        assertEquals(5, Line.next(1).level)   // nothing won yet
        assertEquals(5, Line.next(5).level)   // level 5 is the one that arrives
        assertEquals(10, Line.next(6).level)
        assertEquals(0, Line.done(1)); assertEquals(4, Line.done(5)); assertEquals(0, Line.done(6)); assertEquals(1, Line.done(27))
    }

    @Test fun everyFourthStationIsAnInterchange() {
        assertFalse(Line.station(3).interchange); assertTrue(Line.station(4).interchange); assertTrue(Line.station(8).interchange)
        assertEquals(1, Line.station(3).hints); assertEquals(2, Line.station(4).hints)
    }

    @Test fun theLineNeverRunsOutOfNames() {
        val names = (1..48).map { Line.station(it).name }
        assertEquals(48, names.toSet().size)
        assertEquals("Harbour 2", Line.station(49).name)
        assertEquals("Terminus 3", Line.station(144).name)
        assertEquals("Harbour", Line.station(0).name) // never below the first stop
    }

    @Test fun threeGoalsADayTheSameForEveryone() {
        for (day in 20_000..20_400) {
            val g = Goals.forDay(day)
            assertEquals(3, g.toSet().size)
            assertEquals(g, Goals.forDay(day))
            assertNotEquals(g[0], Goals.forDay(day + 1)[0])
            assertNotEquals(g[1], Goals.forDay(day + 1)[1])
            assertNotEquals(g[2], Goals.forDay(day + 1)[2])
            assertNull(g[0].place); assertNull(g[1].place); assertTrue(g[2].place != null)
        }
        // Over time every goal comes up.
        assertEquals(Goal.entries.toSet(), (20_000..20_100).flatMap { Goals.forDay(it) }.toSet())
    }

    @Test fun goalsAddUpOrKeepTheBestRound() {
        val goals = listOf(Goal.ARROWS_60, Goal.COMBO_8, Goal.PACK)
        var p = IntArray(3)
        p = Goals.advance(goals, p, RoundFacts(won = false, cleared = 25, perfect = false, combo = 5, hinted = false, kind = RoundKind.CAMPAIGN))
        assertEquals(listOf(25, 5, 0), p.toList()) // a lost round still counts its arrows and combo
        p = Goals.advance(goals, p, RoundFacts(true, 20, true, 3, false, RoundKind.PACK))
        assertEquals(listOf(45, 5, 1), p.toList()) // the combo keeps its best, the pack cube counts
        p = Goals.advance(goals, p, RoundFacts(true, 40, true, 12, false, RoundKind.CAMPAIGN))
        assertEquals(listOf(60, 8, 1), p.toList()) // never past the target
        assertEquals(3, Goals.done(goals, p))
        assertEquals(0, Goals.done(goals, IntArray(0))) // a new day starts empty
    }

    @Test fun goalsOnlyCountTheRightRounds() {
        val lost = RoundFacts(false, 10, false, 2, true, RoundKind.ENDLESS)
        val won = RoundFacts(true, 10, false, 2, true, RoundKind.ENDLESS)
        assertEquals(0, Goal.ENDLESS_2.gain(lost)); assertEquals(1, Goal.ENDLESS_2.gain(won))
        assertEquals(0, Goal.NO_HINT_2.gain(won)); assertEquals(0, Goal.PERFECT.gain(won)); assertEquals(0, Goal.CAMPAIGN.gain(won))
        assertEquals(1, Goal.WINS_2.gain(won))
    }
}
