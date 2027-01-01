package com.cubit.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AsksTest {
    private val day = 20_818
    private fun ask(s: AskState = AskState(), won: Boolean = true, solved: Int = 57, moment: Boolean = false, level: Int? = null, online: Boolean = true, donate: Boolean = true, roll: Float = 0f, rate: Boolean = false) =
        Asks.pick(s, AskRound(won, solved, moment, level, online, donate, rate), day, roll)
    private val asked = AskState(koFiFirst = true, moodDay = day - 30)

    @Test fun aCoffeeAtProudMoments() {
        assertNull(ask(asked))
        assertEquals(Ask.KOFI, ask(asked, moment = true))
        assertEquals(Ask.KOFI, ask(asked, solved = 200))
        assertNull(ask(asked, moment = true, donate = false))
        assertNull(ask(asked, moment = true, won = false))
        assertNull(ask(AskState(koFiOff = true, moodDay = day - 30), moment = true))
        assertNull(ask(AskState(koFiDay = day - 59, koFiFirst = true, moodDay = day - 90), moment = true))
        assertEquals(Ask.KOFI, ask(AskState(koFiDay = day - 60, koFiFirst = true, moodDay = day - 90), moment = true))
    }

    @Test fun theFirstCoffeeAskWaitsForTheOtherQuestion() {
        assertEquals(Ask.MOOD, ask(solved = 20))
        assertNull(ask(AskState(moodDay = day - 6), solved = 20))
        assertEquals(Ask.KOFI, ask(AskState(moodDay = day - 7), solved = 23))
        assertEquals(Ask.KOFI, ask(solved = 20, online = false))
    }

    /** The Play build asks for a rating where the others ask for a coffee, and as seldom. */
    @Test fun thePlayBuildAsksForARating() {
        fun play(s: AskState, won: Boolean = true, solved: Int = 57, moment: Boolean = false) = ask(s, won = won, solved = solved, moment = moment, donate = false, rate = true)
        assertEquals(Ask.RATE, play(asked, moment = true))
        assertEquals(Ask.RATE, play(AskState(moodDay = day - 7), solved = 23))
        assertNull(play(asked, won = false, moment = true))
        assertNull(play(AskState(koFiOff = true, moodDay = day - 30), moment = true))
        assertNull(play(AskState(koFiDay = day - 59, koFiFirst = true, moodDay = day - 90), moment = true))
    }

    @Test fun moneyAndFeedbackNeverInOneWeek() {
        for (ago in 0..6) {
            assertNull(ask(AskState(koFiDay = day - ago, koFiFirst = true), level = 3, won = false))
            assertNull(ask(AskState(koFiDay = day - ago, koFiFirst = true)))
            assertNotEquals(Ask.KOFI, ask(AskState(koFiFirst = true, moodDay = day - 30, levelDay = day - ago), moment = true, level = 3))
        }
    }

    @Test fun howHardALevelWas() {
        assertEquals(Ask.LEVEL, ask(solved = 1, level = 1))
        assertEquals(Ask.LEVEL, ask(solved = 1, level = 2, won = false))
        assertNull(ask(solved = 1, level = 1, roll = 0.3f))
        assertNull(ask(solved = 1, level = 13))
        assertNull(ask(solved = 1, level = 2, online = false))
        assertNull(ask(AskState(levelDay = day), solved = 3, level = 3))
        assertNull(ask(AskState(levelDay = day - 1, levelsAsked = setOf("3")), solved = 3, level = 3))
    }

    @Test fun nothingIsSentWithRankingsOff() { assertNull(ask(online = false, solved = 12)) }

    @Test fun thePlayBuildsNotesLeaveOutKoFi() {
        val notes = whatsNew(java.io.File("../CHANGELOG.md").readText(), "1.13.0")
        assertEquals(notes.size - 1, withoutKoFi(notes).size)
        assertEquals(emptyList<String>(), withoutKoFi(notes).filter { "Sponsors" in it || "coffee" in it })
    }
}
