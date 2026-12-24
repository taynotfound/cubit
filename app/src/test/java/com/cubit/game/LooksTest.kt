package com.cubit.game

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LooksTest {
    private fun c(hex: String) = Looks.parseHex(hex)!!
    private val night = intArrayOf(c("0B0B0D"), c("1F2026"), c("FFB020"), c("FFB020"), c("ECECF0"), c("18181C"))

    @Test fun aLookTravelsAsACode() {
        val code = Looks.encode(Look(night, corners = 2, font = 3))
        assertEquals("10b0b0d1f2026ffb020ffb020ececf018181c23", code)
        val back = Looks.decode(code)!!
        assertArrayEquals(night, back.colors); assertEquals(2, back.corners); assertEquals(3, back.font)
        // In a link or a whole message, the code is found.
        assertNotNull(Looks.decode("cubit://look/$code"))
        assertNotNull(Looks.decode("https://taynotfound.github.io/cubit/open.html?look=$code"))
        assertNotNull(Looks.decode("My Cubit look: ${code.uppercase()} try it"))
    }

    @Test fun aBrokenCodeIsNoLook() {
        assertNull(Looks.decode(""))
        assertNull(Looks.decode("10b0b0d1f2026ffb020ffb020ececf018181c"))      // cut short
        assertNull(Looks.decode("10b0b0d1f2026ffb020ffb020ececf018181c93"))    // corners that don't exist
        assertNull(Looks.decode("10b0b0d1f2026ffb020ffb020ececf018181c27"))    // lettering that doesn't exist
        assertNull(Looks.decode("20b0b0d1f2026ffb020ffb020ececf018181c23"))    // a format from the future
    }

    @Test fun hexColours() {
        assertEquals("#0E1B3D", Looks.hex(c("0e1b3d")))
        assertEquals(c("FFCC00"), c("#fc0"))
        assertNull(Looks.parseHex("#12345")); assertNull(Looks.parseHex("zzzzzz")); assertNull(Looks.parseHex(""))
    }

    @Test fun contrastIsTheUsualMeasure() {
        assertEquals(21.0, Looks.contrast(c("000000"), c("FFFFFF")), 0.01)
        assertEquals(1.0, Looks.contrast(c("777777"), c("777777")), 0.001)
    }

    /** A sensible look is shown exactly as picked, and so is every colourway Cubit ships, copied as a starting point. */
    @Test fun aReadableLookIsLeftAlone() {
        assertArrayEquals(night, Looks.shown(night))
        val src = java.io.File("src/main/java/com/cubit/game/Prefs.kt").readText()
        val themes = Regex("""Theme\("([^"]+)",(.*)""").findAll(src).map { m ->
            m.groupValues[1] to Regex("""Color\.rgb\((\d+), (\d+), (\d+)\)|Color\.(WHITE|BLACK)""").findAll(m.groupValues[2]).take(Looks.SLOTS).map { c ->
                when (c.groupValues[4]) { "WHITE" -> c("FFFFFF"); "BLACK" -> c("000000"); else -> c("%02x%02x%02x".format(c.groupValues[1].toInt(), c.groupValues[2].toInt(), c.groupValues[3].toInt())) }
            }.toList().toIntArray()
        }.toList()
        assertTrue(themes.size >= 17)
        for ((name, colors) in themes) assertArrayEquals(name, colors, Looks.shown(colors))
    }

    /** Whatever is picked, the game stays readable: every colour the same is the worst there is. */
    @Test fun anUnreadableLookIsNudged() {
        for (all in listOf("000000", "FFFFFF", "808080", "FF3D7F", "0E1B3D")) {
            val s = Looks.shown(IntArray(Looks.SLOTS) { c(all) })
            assertTrue(all, Looks.contrast(s[Looks.TEXT], s[Looks.BG]) >= 4.5)
            assertTrue(all, Looks.contrast(s[Looks.TEXT], s[Looks.PANEL]) >= 4.0)
            assertTrue(all, Looks.contrast(s[Looks.INK], s[Looks.FACE]) >= 2.3)
            assertTrue(all, Looks.contrast(s[Looks.ACCENT], s[Looks.BG]) >= 2.5)
            assertTrue(all, Looks.contrast(s[Looks.FACE], s[Looks.BG]) >= 1.12)
            assertEquals(c(all), s[Looks.BG]) // the ground is the one colour everything else gives way to
        }
        // A dark panel under dark text on a light ground: the panel gives way, the text stays as picked.
        val s = Looks.shown(intArrayOf(c("FFFFFF"), c("EEEEEE"), c("111111"), c("1F4FBF"), c("111111"), c("000000")))
        assertEquals(c("111111"), s[Looks.TEXT])
        assertTrue(Looks.contrast(s[Looks.TEXT], s[Looks.PANEL]) >= 4.0)
    }
}
