package com.cubit.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LessonSeriesTest {
    private fun day(y: Int, m: Int, d: Int) = (java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { clear(); set(y, m - 1, d) }.timeInMillis / 86_400_000L).toInt()

    /** Every arrow whose way out runs through a wormhole. */
    private fun throughRing(p: Puzzle) = p.paths.indices.count { a -> p.exit(a).any { p.warp[it] >= 0 } }

    @Test fun eachLessonShowsOnlyItsOwnArrowAndCanBeSolved() {
        for (l in Lesson.entries) {
            val p = l.build(generate(l.spec))
            assertTrue("${l.name} is solvable", solvable(p))
            assertEquals("${l.name} bombs", l == Lesson.BOMBS, p.bombs.any { it })
            assertEquals("${l.name} two-way", l == Lesson.TWO_WAY, p.twoWay.any { it })
            assertEquals("${l.name} wormholes", l == Lesson.WORMHOLES, p.warp.any { it >= 0 })
            assertEquals("${l.name} hydras", l == Lesson.HYDRA, p.hydra.any { it })
            assertTrue("${l.name} has no locks", p.keys.all { it < 0 })
            assertTrue("${l.name} is a small cube", p.paths.size in 12..60)
        }
        val bombs = Lesson.BOMBS.build(generate(Lesson.BOMBS.spec))
        assertTrue("a bomb takes a handful of neighbours", bombs.bombs.indices.any { bombs.bombs[it] && bombs.cleared(it, BooleanArray(bombs.paths.size)).size >= 6 })
        val worm = Lesson.WORMHOLES.build(generate(Lesson.WORMHOLES.spec))
        assertTrue("arrows leave through a ring", throughRing(worm) >= 4)
        assertTrue("the pink arrow leaves through a ring", worm.exit(0).any { worm.warp[it] >= 0 })
        val two = Lesson.TWO_WAY.build(generate(Lesson.TWO_WAY.spec))
        val occ = IntArray(two.cube.size) { -1 }; two.paths.forEachIndexed { i, path -> path.forEach { occ[it] = i } }
        assertTrue("a two-way arrow can back out at the start", two.paths.indices.any { two.twoWay[it] && two.way(it, occ, BooleanArray(two.paths.size)) == Puzzle.TAIL })
        val hy = Lesson.HYDRA.build(generate(Lesson.HYDRA.spec))
        val on = IntArray(hy.cube.size) { -1 }; hy.paths.forEachIndexed { i, path -> path.forEach { on[it] = i } }
        fun clear(a: Int, cells: IntArray) = cells.all { on[it] < 0 || on[it] == a }
        assertTrue("a half-blocked hydra stands in the pink arrow's way", hy.exit(0).map { on[it] }.any { it > 0 && hy.hydra[it] && clear(it, hy.exit(it)) != clear(it, hy.tailExit(it)) })
    }

    @Test fun theCampaignTeachesOneArrowBeforeEachLevel() {
        val met = HashSet<String>()
        val order = (1..8).map { level -> Lesson.due(level, met, plain = false, hydraMode = false)?.also { met += it.name } }
        assertEquals(listOf(null, Lesson.BOMBS, Lesson.TWO_WAY, Lesson.WORMHOLES, Lesson.HYDRA, null, null, null), order)
        assertTrue("levels before the last of the three have no special arrows", (1 until Lesson.WORMHOLES.level).none { specForLevel(it).special })
        // Someone far into the campaign gets only what is new to them.
        val old = setOf("BOMBS", "TWO_WAY", "WORMHOLES")
        assertEquals(Lesson.HYDRA, Lesson.due(40, old, plain = false, hydraMode = false))
        assertNull(Lesson.due(40, old + "HYDRA", plain = false, hydraMode = true))
        // Plain cubes have nothing to learn, unless the mode is Hydra; and Hydra teaches its arrow at any level.
        assertNull(Lesson.due(40, emptySet(), plain = true, hydraMode = false))
        assertEquals(Lesson.HYDRA, Lesson.due(1, emptySet(), plain = true, hydraMode = true))
    }

    @Test fun aSeriesOpensACubeEveryThreeDaysAndSkipsDecember() {
        assertNull(Series.on(day(2026, 12, 24)))
        val first = Series.on(day(2027, 1, 1))!!
        assertEquals(1, first.open); assertEquals("January", first.name); assertEquals(202701, first.id)
        assertEquals(1, Series.on(day(2027, 1, 3))!!.open)
        assertEquals(2, Series.on(day(2027, 1, 4))!!.open)
        assertEquals(10, Series.on(day(2027, 1, 28))!!.open)
        assertEquals(10, Series.on(day(2027, 1, 31))!!.open)
        assertEquals(10, Series.on(day(2027, 2, 28))!!.open) // the shortest month still gets all ten
        assertEquals(28, Series.opensOn(10))
    }

    @Test fun aSeriesChangesKindEveryMonthAndBuildsSolvableCubes() {
        val kinds = (1..11).map { Series.kindOf(2027, it) }
        assertTrue("neighbouring months differ", kinds.zipWithNext().all { (a, b) -> a != b })
        assertTrue("a year sees every kind", kinds.toSet().size == Series.Kind.entries.size)
        assertTrue("the same month differs the year after", Series.kindOf(2027, 1) != Series.kindOf(2028, 1))
        for (k in Series.Kind.entries) for (i in listOf(1, 10)) {
            val s = Series.spec(202701, k, i)
            assertTrue("$k $i size", s.n in 5..18)
            if (s.n <= 12) assertTrue("$k $i solvable", solvable(generate(s)))
        }
        assertNotNull(Series.spec(202701, Series.Kind.GIANTS, 10))
    }

    @Test fun seriesStatusReadsLikeTheHomeCard() {
        assertEquals("Cube 3 is open · 2 to catch up", Series.status(3, emptySet()))
        assertEquals("Cube 3 is open", Series.status(3, setOf(1, 2)))
        assertEquals("Cube 3 done · more to come", Series.status(3, setOf(1, 2, 3)))
        assertEquals("1 cube to catch up", Series.status(3, setOf(1, 3)))
        assertEquals("All 10 done · stamp earned", Series.status(10, (1..10).toSet()))
    }
}
