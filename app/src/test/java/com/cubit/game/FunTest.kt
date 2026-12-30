package com.cubit.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FunTest {
    private fun texts(lang: String) = Fun.parse(File("src/main/assets/fun/$lang.txt").readLines().asSequence())
    private fun story(lang: String) = texts(lang)["story"].orEmpty().map { Chapter.of(it) }

    @Test fun everyLanguageHasItsJokesAndTheWholeStory() {
        val sections = setOf("splash", "loading", "win", "lose", "late", "sulk", "story")
        val levels = story("en").map { it!!.level }
        assertEquals("the story has to be in order", levels.sorted().distinct(), levels)
        for ((lang, _) in I18n.LANGS) {
            val t = texts(lang)
            assertEquals(lang, sections, t.keys)
            // Long ones don't fit: under the name, or in an arrow's speech bubble.
            for ((name, most) in listOf("splash" to 60, "loading" to 70, "win" to 90, "lose" to 90, "late" to 90, "sulk" to 34)) {
                assertTrue("$lang $name", t.getValue(name).size >= 3)
                t.getValue(name).forEach { assertTrue("$lang $name is too long (${it.length}): $it", it.length <= most) }
                assertEquals("$lang $name has one twice", t.getValue(name).size, t.getValue(name).toSet().size)
            }
            assertEquals("$lang story", levels, story(lang).map { it?.level })
            story(lang).forEach { assertTrue("$lang level ${it!!.level}", it.title.isNotBlank() && it.text.length > 40 && "\\" !in it.text) }
        }
        assertTrue("Even runs on an Echo Show!" in texts("en").getValue("splash"))
    }

    @Test fun everyBossHasItsPage() {
        val levels = story("en").map { it!!.level }
        for (l in listOf(25, 50, 75, 100)) assertTrue("level $l", l in levels)
    }

    @Test fun theStoryIsToldOnceAndInOrder() {
        val all = listOf(1, 4, 25, 26, 50).map { Chapter(it, "t", "x") }
        fun next(level: Int, seen: Int, bosses: Boolean = true) = Chapter.next(all, level, seen, bosses)?.level
        assertEquals(1, next(1, 0)); assertNull(next(1, 1)); assertNull(next(3, 1)); assertEquals(4, next(4, 1))
        assertEquals("someone halfway up starts at the newest", 26, next(40, 0))
        assertEquals(25, next(25, 4)); assertNull(next(25, 4, bosses = false)); assertEquals(26, next(26, 4, bosses = false))
        assertNull(next(30, 26))
    }

    @Test fun bossesComeEvery25Levels() {
        assertEquals(listOf(25, 50, 75, 100), (1..120).filter { Boss.isBoss(it) })
        assertEquals(listOf(Boss.RESTLESS, Boss.DISGUISE, Boss.DARK, Boss.ALL, Boss.RESTLESS), listOf(25, 50, 75, 100, 125).map { Boss.of(it) })
        assertNull(Boss.of(24)); assertNull(Boss.of(0))
        // What a player can't have, or asked not to have, isn't put on them.
        for (l in 25..500 step 25) {
            assertFalse(Boss.of(l, still = true)?.restless == true)
            assertFalse(Boss.of(l, marked = true)?.disguise == true)
            assertFalse(Boss.of(l, glass = true)?.dark == true)
        }
        assertNull(Boss.of(25, still = true, marked = true, glass = true))
    }

    @Test fun sillyBadgesAreTheOnesTheSwitchHides() {
        // Badges are looked up by name, but the switch goes by their place.
        assertEquals(listOf(Achievement.MIND_THE_GAP, Achievement.SCENIC, Achievement.LAST_CALL, Achievement.BOSS), Achievement.entries.filter { it.silly })
        assertTrue("the server takes 40", Achievement.entries.size <= 40)
    }

    @Test fun shapesCanBeSolved() {
        for (f in Form.ALL) for (k in 0 until 6) {
            val p = generate(f.spec(k)); val cube = p.cube
            assertEquals(f.dims.toList(), cube.dims.toList())
            val occ = IntArray(cube.size) { -1 }
            p.paths.forEachIndexed { i, path -> path.forEach { c ->
                assertEquals("${f.key} overlap", -1, occ[c]); assertFalse("${f.key}: an arrow on the picture", cube.blank?.get(c) == true); occ[c] = i
            } }
            val room = cube.size - (cube.blank?.count { it } ?: 0)
            val cover = occ.count { it >= 0 } * 100 / room
            assertTrue("${f.key} $k is only $cover% covered", cover >= 75)
            val left = p.paths.indices.toMutableSet()
            while (left.isNotEmpty()) {
                val free = left.firstOrNull { a -> cube.ray(p.paths[a].last(), p.dirs[a]).all { occ[it] < 0 || occ[it] == a } }
                assertTrue("${f.key} $k is stuck", free != null)
                p.paths[free!!].forEach { occ[it] = -1 }; left.remove(free)
            }
        }
        assertNotEquals(fingerprint(generate(Form.ALL[0].spec(0))), fingerprint(generate(Form.ALL[0].spec(1))))
    }

    @Test fun walkingAroundABoxComesBack() {
        for (f in Form.BOXES) { val cube = Cube(f.longest, f.dims)
            for (c in 0 until cube.size step 7) for (d in cube.tangents(c)) {
                val around = 2 * (f.dims[d / 2] + f.dims[cube.face[c] / 2])
                var cur = c; var dir = d
                repeat(around) { val s = cube.step(cur, dir); cur = s / 8; dir = s % 8; assertTrue(cur >= 0) }
                assertEquals(f.key, c * 8 + d, cur * 8 + dir)
            } }
    }

    @Test fun picturesStandUprightOnTheFront() {
        val f = Form.of("tree")!!; val cube = Cube(f.longest, f.dims, f.picture); val blank = cube.blank!!
        assertEquals(6 * f.picture!!.sumOf { r -> r.count { it == '#' } }, blank.count { it })
        // The trunk is below the crown, and the crown is wider.
        fun width(y: Int) = (0 until cube.size).count { cube.face[it] == 4 && cube.py[it] == y && blank[it] }
        assertTrue(width(-7) < width(-3)); assertEquals(0, width(-9))
    }
}
