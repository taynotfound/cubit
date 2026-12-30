package com.cubit.game

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The language tables (src/main/assets/i18n) against the code. A sentence added to the code needs a line in each
 * table; a line whose sentence is gone has to go; and a translation must keep what the app fills in.
 */
class I18nTest {
    @After fun english() = I18n.use("en", emptySequence())

    private val langs = I18n.LANGS.map { it.first } - "en"
    private fun table(lang: String) = I18n.parse(File("src/main/assets/i18n/$lang.tsv").readLines().asSequence())

    /** Every text the code hands to tr("…"), read from the sources. */
    private fun sentences(): Set<String> {
        val out = HashSet<String>()
        val files = File("src").walkTopDown().filter { it.extension == "kt" && "/test/" !in it.path.replace('\\', '/') }
        for (f in files) {
            val s = f.readText(); var at = 0
            while (true) {
                at = s.indexOf("tr(\"", at); if (at < 0) break
                val word = at > 0 && (s[at - 1].isLetterOrDigit() || s[at - 1] == '_')
                var i = at + 4; val b = StringBuilder(); var plain = true
                while (s[i] != '"') {
                    if (s[i] == '\\') {
                        when (val c = s[i + 1]) {
                            'n' -> b.append('\n'); 't' -> b.append('\t')
                            'u' -> { b.append(s.substring(i + 2, i + 6).toInt(16).toChar()); i += 4 }
                            else -> b.append(c)
                        }
                        i += 2
                    } else { if (s[i] == '$') plain = false; b.append(s[i]); i++ }
                }
                if (!word) { assertTrue("${f.name}: tr(\"$b\") has a \$ in it; hand the value over as {0} instead", plain); out.add(b.toString()) }
                at = i
            }
        }
        return out
    }

    /** The names kept as data (modes, badges, packs, colourways, goals, lessons, months), which screens show through tr. */
    private fun names(): Set<String> {
        I18n.use("en", emptySequence())
        return buildSet {
            Difficulty.entries.forEach { add(it.label); add(it.blurb) }
            Achievement.entries.forEach { add(it.title); add(it.blurb) }
            // Packs and colourways need Android's Color to load, so their names are read from the source instead.
            val prefs = File("src/main/java/com/cubit/game/Prefs.kt").readText()
            Regex("""\bpack\("([^"]+)", "([^"]+)"""").findAll(prefs).forEach { add(it.groupValues[1]); add(it.groupValues[2]) }
            Regex("""\bTheme\("([^"]+)"""").findAll(prefs).forEach { add(it.groupValues[1]) }
            Regex("""Pack\(MY_PACK, "([^"]+)"""").findAll(prefs).forEach { add(it.groupValues[1]) }
            add(MY_PACK)
            Goal.entries.forEach { add(it.text) }
            Lesson.entries.forEach { add(it.title); add(it.about); add(it.coach); add(it.afterFirst); add(it.learnt) }
            Series.Kind.entries.forEach { add(it.title); add(it.about) }
            addAll(Series.MONTHS)
            Powerup.entries.forEach { add(it.label) }
            Form.ALL.forEach { add(it.title); add(it.about) }
            Boss.entries.forEach { add(it.rule) }
            ExitStyle.entries.forEach { add(it.title) }
            addAll(I18n.WORDS)
        }
    }

    private fun holes(s: String) = Regex("\\{\\d}").findAll(s).map { it.value }.toSortedSet()
    private fun formats(s: String) = Regex("%[\\d.,]*[dfs]").findAll(s).map { it.value }.toList()

    @Test fun everySentenceIsInEveryTable() {
        val want = sentences() + names()
        assertTrue("found only ${want.size} sentences: is the test still reading the sources?", want.size > 900)
        for (lang in langs) {
            val t = table(lang)
            val missing = (want - t.keys).sorted()
            assertTrue("$lang.tsv has no line for ${missing.size} texts; add \"English<TAB>translation\" for each:\n" + missing.joinToString("\n"), missing.isEmpty())
            val stale = (t.keys - want).sorted()
            assertTrue("$lang.tsv has ${stale.size} lines the code no longer uses; remove them:\n" + stale.joinToString("\n"), stale.isEmpty())
        }
    }

    @Test fun translationsKeepWhatTheAppFillsIn() {
        for (lang in langs) for ((en, text) in table(lang)) {
            assertEquals("$lang: {0}, {1}… of \"$en\"", holes(en), holes(text))
            assertEquals("$lang: number formats of \"$en\"", formats(en), formats(text))
            assertEquals("$lang: line breaks of \"$en\"", en.count { it == '\n' }, text.count { it == '\n' })
            // Pieces are joined on screen ("Door 3, " + "done"), so a space at either end has to stay.
            assertEquals("$lang: the space before \"$en\"", en.startsWith(" "), text.startsWith(" "))
            assertEquals("$lang: the space after \"$en\"", en.endsWith(" "), text.endsWith(" "))
            assertTrue("$lang: \"$en\" is empty", text.isNotBlank() || en.isBlank())
        }
    }

    /** The split-flap signs have a fixed number of cells and only capital letters, digits and a few signs. */
    @Test fun signsFitTheirCells() {
        val cells = mapOf("LOADING" to 7, "WELCOME" to 7, "SAVED RUN" to 9, "HELD" to 4)
        for (lang in langs) {
            val t = table(lang)
            for ((en, n) in cells) assertTrue("$lang: \"${t[en]}\" for $en is longer than $n cells", t.getValue(en).length <= n)
            assertTrue("$lang: \"${t["LEVEL %03d"]}\"", t.getValue("LEVEL %03d").format(7).length <= 9)
            assertEquals("$lang: one letter for each day, Monday first", 7, t.getValue("MTWTFSS").length)
        }
    }

    /** Turkish capitals keep the dot on the İ; names that are not Turkish keep theirs plain. */
    @Test fun capitalsTheWayTheLanguageWritesThem() {
        assertEquals("CUBIT · LIGHT", "Cubit · light".caps())
        I18n.use("tr", emptySequence())
        assertEquals("İSTATİSTİKLER", "İstatistikler".caps())
        assertEquals("SİL", "Sil".caps())
        assertEquals("ISI", "ısı".caps())
        assertEquals("CUBIT İLE TWIST, GITHUB VE KO-FI", "Cubit ile Twist, GitHub ve Ko-fi".caps())
    }

    @Test fun fillsInAndFallsBack() {
        I18n.use("de", sequenceOf("Door {0} is open\tTür {0} ist offen", "{0} of {1}\t{0} von {1}", "\\sin %d:%02d\t\\sin %d:%02d", "Two\\nlines\tZwei\\nZeilen", "a note without a tab"))
        assertEquals("Tür 7 ist offen", tr("Door {0} is open", 7))
        assertEquals("3 von 10", tr("{0} of {1}", 3, 10))
        assertEquals(" in 1:05", tr(" in %d:%02d").format(1, 5))
        assertEquals("Zwei\nZeilen", tr("Two\nlines"))
        assertEquals("Nothing for {me}", tr("Nothing for {me}"))
        assertEquals("No line for 4", tr("No line for {0}", 4))
        assertFalse(I18n.has("a note without a tab"))
    }

    /** Labels are made and kept in English (boards, saved scores); a screen shows them in the player's language. */
    @Test fun labelsAreShownTranslated() {
        assertEquals("Level 12 · full clear", trLabel("Level 12 · full clear"))
        I18n.use("de", sequenceOf("Level {0}\tLevel {0}", "full clear\talles geräumt", "Daily {0}\tTageswürfel {0}", "Week of {0}\tWoche ab {0}", "Free {0}\tFrei {0}",
            "Advent door {0}\tTürchen {0}", "{0} series {1}\t{0}-Serie {1}", "January\tJanuar", "Endless {0}\tEndlos {0}", "Daily endless {0}\tTages-Endlos {0}",
            "{0}'s challenge\tDuell mit {0}", "Lesson\tLektion", "Bombs\tBomben", "Pocket\tTasche", "Community\tGemeinschaft", "Easy\tLeicht", "Cube of {0}\tWürfel von {0}", "Your cube\tDein Würfel"))
        assertEquals("Level 12 · alles geräumt", trLabel("Level 12 · full clear"))
        assertTrue(trLabel("Daily 5 Dec"), trLabel("Daily 5 Dec").startsWith("Tageswürfel 5. Dez"))
        assertTrue(trLabel("Week of 30 Mar"), trLabel("Week of 30 Mar").startsWith("Woche ab 30. M"))
        assertEquals("Frei 7×7", trLabel("Free 7×7"))
        assertEquals("Türchen 24", trLabel("Advent door 24"))
        assertEquals("Januar-Serie 3", trLabel("January series 3"))
        assertEquals("Endlos 4", trLabel("Endless 4"))
        assertEquals("Tages-Endlos 2", trLabel("Daily endless 2"))
        assertEquals("Duell mit Mira", trLabel("Mira's challenge"))
        assertEquals("Lektion · Bomben", trLabel("Lesson · Bombs"))
        assertEquals("Würfel von Mira", trLabel("Cube of Mira"))
        assertEquals("Dein Würfel", trLabel("Your cube"))
        assertEquals("Tasche 3/10", trLabel("Pocket 3/10"))
        assertEquals("Mein Paket 2/5", trLabel("Mein Paket 2/5"))                 // a player's own pack name stays as typed
        assertEquals("Gemeinschaft · Easy", trLabel("Community · Easy"))             // and so does the name of someone's cube
    }

    @Test fun picksTheLanguage() {
        assertEquals("de", I18n.pick(null, listOf("de")))
        assertEquals("en", I18n.pick(null, listOf("it")))
        assertEquals("de", I18n.pick(null, listOf("it", "de", "fr")))   // the first of the phone's languages Cubit speaks
        assertEquals("fr", I18n.pick("fr", listOf("de")))
        assertEquals("de", I18n.pick("xx", listOf("de")))
        assertEquals("en", I18n.pick(null, emptyList()))
        assertEquals("zh-TW", I18n.pick(null, listOf("zh-TW", "de")))
        assertEquals("zh", I18n.code("zh", "Hans", "CN"))
        assertEquals("zh", I18n.code("zh", "", "SG"))
        assertEquals("zh-TW", I18n.code("zh", "Hant", "HK"))
        assertEquals("zh-TW", I18n.code("zh", "", "TW"))
        assertEquals("pt", I18n.code("pt", "", "PT"))
    }
}
