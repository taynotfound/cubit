package com.cubit.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PuzzleTest {
    @Test fun stepsWrapAroundTheCube() {
        val cube = Cube(3)
        // Walking straight 12 cells (4 faces × 3) in any direction returns to the start.
        for (c in 0 until cube.size) for (d in cube.tangents(c)) {
            var cur = c; var dir = d
            repeat(12) { val s = cube.step(cur, dir); cur = s / 8; dir = s % 8; assertTrue(cur >= 0) }
            assertEquals(c, cur)
        }
    }

    @Test fun generatedLevelsAreValidAndSolvable() {
        for (level in listOf(1, 2, 5, 10, 25, 60, 120)) {
            val p = generate(specForLevel(level))
            val cube = p.cube
            val occ = IntArray(cube.size) { -1 }
            p.paths.forEachIndexed { i, path ->
                assertTrue(path.size >= 2)
                for (c in path) { assertEquals("overlap", -1, occ[c]); occ[c] = i }
                for (k in 1 until path.size) {
                    assertTrue("body not connected", cube.tangents(path[k - 1]).any { cube.step(path[k - 1], it) / 8 == path[k] })
                }
                assertTrue("head dir not tangent", p.dirs[i] in cube.tangents(path.last()))
            }
            // Greedy: repeatedly remove any free arrow; must clear the whole cube.
            val left = p.paths.indices.toMutableSet()
            while (left.isNotEmpty()) {
                val free = left.firstOrNull { a -> cube.ray(p.paths[a].last(), p.dirs[a]).all { occ[it] < 0 || occ[it] == a } }
                assertTrue("stuck at level $level with ${left.size} left", free != null)
                p.paths[free!!].forEach { occ[it] = -1 }; left.remove(free)
            }
            val cover = p.paths.sumOf { it.size } * 100 / cube.size
            println("level $level n=${cube.n} arrows=${p.paths.size} cover=$cover%")
        }
    }
}

/** FNV-1a over every arrow's cells and direction; server/puzzle_test.go asserts the same values. */
fun fingerprint(p: Puzzle): Long {
    var h = -3750763034362895579L // 14695981039346656037 as signed
    fun mix(v: Long) { h = (h xor v) * 1099511628211L }
    p.paths.forEachIndexed { i, path -> path.forEach { mix(it.toLong()) }; mix(1000L + p.dirs[i]); mix(0xFFFFL) }
    return h
}

val GOLDEN_SPECS = listOf(specForLevel(1), specForLevel(7), specForLevel(30), LevelSpec(2, 2, 123), LevelSpec(14, 20, -987654321), dailySpec(20394), weekSpec(2965))

class GoldenTest {
    // If these change, the server can no longer replay runs: update server/puzzle_test.go in the same commit.
    @Test fun fingerprintsMatchServer() {
        val expected = listOf(-7336180328909340747L, -3800580958801716592L, -1263255144737735575L, -2333106797818041265L, 1859335250571087320L, -7805004108394037706L, 2451205338930652789L)
        assertEquals(expected, GOLDEN_SPECS.map { fingerprint(generate(it)) })
    }
}

class NightmareGoldenTest {
    // Pinned against TestLapFingerprintsMatchApp in server/puzzle_test.go.
    @Test fun lapFingerprintsMatchServer() {
        val specs = listOf(specForLevel(1), specForLevel(30), dailySpec(20394), LevelSpec(5, 4, 9)).map { it.copy(lap = true) }
        val expected = listOf(7105386055276243586L, 6209352114291553430L, 2357449551511870926L, 1908624766125275580L)
        assertEquals(expected, specs.map { fingerprint(generate(it)) })
    }

    @Test fun lapCubesAreSolvableUnderTheLapRule() {
        for (level in listOf(1, 5, 20, 60)) {
            val p = generate(specForLevel(level).copy(lap = true))
            assertTrue(p.lap)
            val occ = IntArray(p.cube.size) { -1 }
            p.paths.forEachIndexed { i, path -> path.forEach { occ[it] = i } }
            val left = p.paths.indices.toMutableSet()
            while (left.isNotEmpty()) {
                val free = left.firstOrNull { a -> p.exit(a).all { occ[it] < 0 || occ[it] == a } }
                assertTrue("lap cube stuck at level $level with ${left.size} left", free != null)
                p.paths[free!!].forEach { occ[it] = -1 }; left.remove(free)
            }
        }
    }

    @Test fun aLapCrossesFourFacesAndComesBack() {
        val cube = Cube(4)
        for (c in 0 until cube.size) for (d in cube.tangents(c)) {
            val l = cube.lap(c, d)
            assertEquals(4 * 4 - 1, l.size)
            assertEquals(4, l.map { cube.face[it] }.toSet().size)
        }
    }
}

/** Special arrows hashed: each bomb and what it blasts, each lock and its key, each two-way arrow and its tail's way
 *  out. TestSpecialsMatchApp in server/puzzle_test.go pins the same values. */
fun specialPrint(p: Puzzle): Long {
    var h = -3750763034362895579L
    fun mix(v: Long) { h = (h xor v) * 1099511628211L }
    for (a in p.paths.indices) {
        if (p.bombs[a]) { mix(a.toLong()); p.blast(a).sorted().forEach { mix(10_000L + it) } }
        if (p.keys[a] >= 0) { mix(20_000L + a); mix(30_000L + p.keys[a]) }
        if (p.twoWay[a]) { mix(40_000L + a); p.tailExit(a).forEach { mix(50_000L + it) } }
    }
    for (c in 0 until p.cube.size) if (p.warp[c] > c) { mix(60_000L + c); mix(70_000L + p.warp[c]) }
    return h
}

class SpecialTest {
    // With the locks of 1.7.0 to 1.7.3, as the server still builds them for runs that don't send noLocks.
    private val specs = listOf(specForLevel(4), specForLevel(30), LevelSpec(14, 20, -987654321), endlessSpec(dailyEndlessSeed(20800), 6)).map { it.copy(locks = true) }

    @Test fun specialsMatchServer() {
        val expected = listOf(-2168532955706612572L, 893908734425870072L, 8367443714046685816L, 776641724789738145L)
        assertEquals(expected, specs.map { specialPrint(generate(it)) })
        // A cube whose wormholes only come off because the pink arrow goes last in solvable.
        assertEquals(-8699279945421698253L, specialPrint(generate(specForLevel(20).copy(locks = true))))
    }

    @Test fun specialsLeaveTheArrowsAlone() {
        for (s in specs.take(3)) {
            val with = generate(s); val without = generate(s.copy(special = false))
            assertEquals(fingerprint(without), fingerprint(with))
            assertTrue("no bombs on $s", with.bombs.count { it } > 0)
            assertTrue("no locks on $s", with.keys.count { it >= 0 } > 0)
            assertTrue("no two-way arrows on $s", with.twoWay.count { it } > 0)
            assertTrue(without.bombs.none { it } && without.keys.all { it < 0 } && without.twoWay.none { it })
            for (a in with.paths.indices) if (with.keys[a] >= 0) assertTrue(with.keys[a] > a && with.keys[a] < with.paths.size)
            assertTrue(!with.bombs[0] && with.keys[0] < 0 && !with.twoWay[0])
        }
        assertTrue(generate(dailySpec(20394)).bombs.none { it })
        assertTrue(generate(specForLevel(30).copy(lap = true)).keys.all { it < 0 })
        assertTrue(!specForLevel(1).special) // 10×10: the first levels have none
    }

    /** Neighbouring days used to settle on the same daily cube; from DAILY_V2 each day is its own. Seeds match puzzle.go. */
    @Test fun dailyCubesDontRepeat() {
        assertEquals(20790 * 1_000_003L + 77, dailySpec(DAILY_V2 - 1).seed) // earlier days keep their cubes
        assertEquals(27_022_249_896L, dailySpec(DAILY_V2).seed)
        val seen = HashSet<Long>()
        for (day in DAILY_V2 until DAILY_V2 + 60) assertTrue("day $day repeats", seen.add(fingerprint(generate(dailySpec(day)))))
    }

    /** Plays a cube out greedily under the full rules (locks, two-way, chain reactions) and returns the taps. */
    private fun playOut(p: Puzzle, preferBombs: Boolean): List<Int> {
        val occ = IntArray(p.cube.size) { -1 }
        p.paths.forEachIndexed { i, path -> path.forEach { occ[it] = i } }
        val gone = BooleanArray(p.paths.size); val taps = ArrayList<Int>()
        while (!gone.all { it }) {
            val free = p.paths.indices.filter { !gone[it] && p.way(it, occ, gone) != Puzzle.STUCK }
            assertTrue("stuck with ${gone.count { !it }} left", free.isNotEmpty())
            val a = if (preferBombs) free.maxBy { if (p.bombs[it]) 1 else 0 } else free.first()
            taps.add(a)
            for (b in p.cleared(a, gone)) { p.paths[b].forEach { occ[it] = -1 }; gone[b] = true }
        }
        return taps
    }

    @Test fun cubesWithSpecialsStaySolvable() {
        for (s in specs) for (prefer in listOf(true, false)) {
            val p = generate(s)
            for (a in p.paths.indices) assertTrue(p.target !in p.blast(a) && a !in p.blast(a))
            val taps = playOut(p, prefer)
            if (prefer) assertTrue("bombs cleared nothing extra on $s", taps.size < p.paths.size)
        }
    }

    @Test fun chainReactionsSpread() {
        // Find a cube where one bomb's blast catches another: the chain must take that one's blast too.
        val p = (1..400).asSequence().map { generate(LevelSpec(16, 8, it * 31L)) }.first { q -> q.paths.indices.any { b -> q.bombs[b] && q.blast(b).any { q.bombs[it] } } }
        val gone = BooleanArray(p.paths.size)
        val a = p.paths.indices.first { b -> p.bombs[b] && p.blast(b).any { p.bombs[it] } }
        val chained = p.blast(a).first { p.bombs[it] }
        assertTrue(p.cleared(a, gone).toSet().containsAll(p.blast(chained).toList()))
    }

    @Test fun wormholesPairOppositeCellsAndKeepCubesSolvable() {
        val cubes = (1..12).map { generate(LevelSpec(12, 8, it * 101L)) }
        assertTrue("no wormholes in a dozen cubes", cubes.any { p -> p.warp.any { it >= 0 } })
        for (p in cubes) {
            val owner = IntArray(p.cube.size) { -1 }; p.paths.forEachIndexed { i, path -> path.forEach { owner[it] = i } }
            for (c in 0 until p.cube.size) if (p.warp[c] >= 0) {
                assertEquals(c, p.warp[p.warp[c]]); assertEquals(p.cube.antipode(c), p.warp[c]); assertEquals(-1, owner[c])
            }
            assertTrue(solvable(p))
        }
    }

    @Test fun fourTwistsGoFullCircle() {
        val p = generate(specForLevel(30)).forPlay()
        val before = p.dirs.copyOf()
        p.turn(4); assertTrue(!before.contentEquals(p.dirs))
        repeat(3) { p.turn(4) }
        assertTrue(before.contentEquals(p.dirs))
        assertTrue("twisting changed the shared cube", generate(specForLevel(30)).dirs.contentEquals(before))
        for (f in 0 until 6) for (d in 0 until 6) if (d / 2 != f / 2) assertTrue(turnDir(d, f) / 2 != f / 2) // stays on the face
    }

    @Test fun nameCubesIgnoreCaseAndSpaces() {
        assertEquals(nameSpec("Tay"), nameSpec("  tay "))
        assertTrue(nameSpec("Tay") != nameSpec("Tai"))
    }

    @Test fun lockedArrowsWaitForTheirKey() {
        val p = generate(specForLevel(30).copy(locks = true))
        val occ = IntArray(p.cube.size) { -1 }
        val gone = BooleanArray(p.paths.size)
        val a = p.keys.indexOfFirst { it >= 0 }
        assertEquals(Puzzle.STUCK, p.way(a, occ, gone)) // an empty board, but the key is still there
        gone[p.keys[a]] = true
        assertEquals(Puzzle.HEAD, p.way(a, occ, gone))
    }

    /** Since 1.7.4 there are no locked arrows: the same cube otherwise, and any arrow with a clear way out leaves. */
    @Test fun newCubesHaveNoLocks() {
        for (s in specs) {
            val locked = generate(s); val open = generate(s.copy(locks = false))
            assertTrue("locks on $s", open.keys.all { it < 0 })
            assertEquals(fingerprint(locked), fingerprint(open))
            assertTrue(locked.bombs.contentEquals(open.bombs) && locked.twoWay.contentEquals(open.twoWay) && locked.warp.contentEquals(open.warp))
            val occ = IntArray(open.cube.size) { -1 }; val gone = BooleanArray(open.paths.size)
            for (a in open.paths.indices) if (locked.keys[a] >= 0) assertEquals(Puzzle.HEAD, open.way(a, occ, gone))
            playOut(open, true)
        }
        assertTrue(!specForLevel(30).locks)
    }
}

class HydraTest {
    private val specs = listOf(specForLevel(1), specForLevel(4), specForLevel(20), specForLevel(30), dailySpec(20394), LevelSpec(14, 20, -987654321)).map { it.copy(hydra = true) }

    /** Each hydra and its tail's way out, each arrow left two-way. TestHydrasMatchApp in server/hydra_test.go pins the same. */
    private fun print(p: Puzzle): Long {
        var h = -3750763034362895579L
        fun mix(v: Long) { h = (h xor v) * 1099511628211L }
        for (a in p.paths.indices) {
            if (p.hydra[a]) { mix(a.toLong()); p.tailExit(a).forEach { mix(10_000L + it) } }
            if (p.twoWay[a]) mix(20_000L + a)
        }
        return h
    }

    @Test fun hydrasMatchServer() = assertEquals(listOf(8061858549886812865L, -3240036490479186662L, 2487668450126207194L, 2552538047903785905L, -5546016278310219372L, -4807574751162479203L), specs.map { print(generate(it)) })

    @Test fun hydrasNeedBothWaysAndKeepCubesSolvable() {
        for (s in specs + (31..60).map { specForLevel(it).copy(hydra = true) } + Form.ALL.map { it.spec(0).copy(hydra = true) }) {
            val p = generate(s); val plain = generate(s.copy(hydra = false))
            assertEquals(fingerprint(plain), fingerprint(p))
            assertTrue(p.bombs.contentEquals(plain.bombs) && p.warp.contentEquals(plain.warp))
            assertTrue("too few hydras on $s", p.hydra.count { it } >= p.paths.size / 10)
            assertTrue(!p.hydra[p.target] && p.paths.indices.none { p.hydra[it] && (p.bombs[it] || p.twoWay[it]) })
            val occ = IntArray(p.cube.size) { -1 }; p.paths.forEachIndexed { i, path -> path.forEach { occ[it] = i } }
            val gone = BooleanArray(p.paths.size)
            while (!gone.all { it }) {
                val free = p.paths.indices.filter { !gone[it] && p.way(it, occ, gone) != Puzzle.STUCK }
                assertTrue("stuck on $s", free.isNotEmpty())
                for (a in free) if (p.hydra[a]) assertTrue((p.exit(a) + p.tailExit(a)).all { occ[it] < 0 || occ[it] == a })
                for (b in p.cleared(free.last(), gone)) { p.paths[b].forEach { occ[it] = -1 }; gone[b] = true }
            }
        }
    }
}
