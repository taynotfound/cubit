package com.cubit.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JourneyTest {
    @Test fun theSizesAreTheOnesTheCampaignPlays() {
        val sizes = Climb.sizes
        assertEquals((10..18).toList(), sizes.map { it.size })
        assertEquals(1, sizes.first().first); assertEquals(3, sizes.first().last)
        assertEquals(25, Climb.full); assertNull(sizes.last().last)
        for (st in sizes) { assertEquals(st.size, specForLevel(st.first).n); st.last?.let { assertEquals(st.size, specForLevel(it).n) } }
    }

    @Test fun theLastLevelOfASizeReachesTheNextOne() {
        assertNull(Climb.arrival(1)); assertNull(Climb.arrival(2)); assertNull(Climb.arrival(0))
        val m = Climb.arrival(3)!!
        assertEquals("11×11", m.name); assertEquals(0, m.star); assertFalse(m.big); assertEquals(1, m.hints)
        assertEquals(3, Climb.next(1).level); assertEquals(3, Climb.next(3).level); assertEquals(6, Climb.next(4).level)
        assertEquals(0, Climb.done(1)); assertEquals(2, Climb.done(3)); assertEquals(0, Climb.done(4)); assertEquals(3, Climb.legLength(2))
    }

    @Test fun halfwayAndFullSizeAreTheBigOnes() {
        assertTrue(Climb.next(10).big); assertEquals("14×14", Climb.next(10).name); assertEquals(2, Climb.next(10).hints)
        assertTrue(Climb.next(22).big); assertEquals("18×18", Climb.arrival(24)!!.name)
        assertFalse(Climb.next(13).big)
    }

    @Test fun atFullSizeEveryFiveLevelsEarnAStar() {
        assertEquals("Star 1", Climb.next(25).name); assertEquals(29, Climb.next(25).level); assertEquals(18, Climb.next(25).size)
        assertEquals(1, Climb.arrival(29)!!.star); assertNull(Climb.arrival(28)); assertNull(Climb.arrival(30))
        assertEquals(2, Climb.next(30).star); assertEquals(34, Climb.next(30).level)
        assertEquals(5, Climb.legLength(27)); assertEquals(2, Climb.done(27)); assertEquals(0, Climb.done(30)); assertEquals(4, Climb.done(34))
        assertFalse(Climb.next(25).big); assertTrue(Climb.arrival(44)!!.big); assertEquals(4, Climb.arrival(44)!!.star)
        assertEquals(0, Climb.stars(1)); assertEquals(0, Climb.stars(29)); assertEquals(1, Climb.stars(30)); assertEquals(4, Climb.stars(45))
        assertEquals(200, Climb.arrival(1024)!!.star) // it never runs out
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
