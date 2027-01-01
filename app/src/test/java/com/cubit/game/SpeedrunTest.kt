package com.cubit.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedrunTest {
    @Test fun everyCubeIsPlainTenByTenAndSolvable() {
        for (day in 20820..20850) for (s in Speedrun(day, Speedrun.dailySeed(day)).specs) {
            assertEquals(10, s.n); assertFalse(s.hasSpecial)
            val p = generate(s)
            assertTrue("day $day", solvable(p))
            assertTrue("day $day: the pink arrow starts free", mustClear(p) > 0)
        }
    }

    /** The server builds the day's cubes itself to check a run. Pinned in speedrun_test.go as well. */
    @Test fun cubesMatchServer() = assertEquals(listOf(-4261576538195084328, 3934454356063130242, -6903327684014224217),
        Speedrun(20820, Speedrun.dailySeed(20820)).specs.map { fingerprint(generate(it)) })

    @Test fun noCubeComesTwice() {
        // generate() may reroll to a seed further on, so compare the cubes themselves.
        val cubes = (20820..20850).flatMap { d -> Speedrun(d, Speedrun.dailySeed(d)).specs.map { generate(it).paths.map(IntArray::toList) } }
        assertEquals(cubes.size, cubes.toSet().size)
    }

    @Test fun splitsAddUpToTheTotal() {
        val r = Speedrun(null, 1)
        assertEquals(0, r.cube); assertEquals(0L, r.totalMs)
        r.finishCube(40_000); r.finishCube(65_500)
        assertEquals(2, r.cube); assertFalse(r.done)
        r.finishCube(102_390); r.finishCube(999_999)
        assertTrue(r.done)
        assertEquals(listOf(40_000L, 25_500L, 36_890L), r.splits)
        assertEquals(102_390L, r.totalMs)
    }

    @Test fun aFriendsRunIsComparedCubeByCube() {
        val r = Speedrun(null, 1, SpeedrunLink(null, 1, listOf(40_050, 20_000, 30_000), "Mia"))
        assertEquals(60_050L, r.rivalMs(1))
        assertEquals(-3_200L, r.behind(0, 36_899)) // 0:36.8 against 0:40.0
        assertEquals(0L, r.behind(0, 40_001)); assertEquals(1_000L, r.behind(2, 91_099))
        assertEquals(null, Speedrun(null, 1).behind(0, 5))
    }

    @Test fun timesReadLikeAStopwatch() {
        assertEquals("1:42.3", Speedrun.time(102_390)); assertEquals("0:05.0", Speedrun.time(5_000)); assertEquals("12:00.9", Speedrun.time(720_999))
        assertEquals("3.2", Speedrun.gap(3_299))
    }

    /** The cube on the opening screen. A phone once failed to start while building a cube this size. */
    @Test fun theIntroCubeBuilds() = assertTrue(solvable(generate(LevelSpec(4, 3, 2026))))
}
