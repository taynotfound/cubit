package com.cubit.game

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class MedalsTest {
    @Test fun aMedalIsTheBestWinSoFar() {
        var m = ""
        m = Medals.raise(m, 3, Medals.SILVER)
        assertEquals("002", m)
        assertEquals(Medals.SILVER, Medals.get(m, 3))
        m = Medals.raise(m, 3, Medals.BRONZE)          // a worse win changes nothing
        assertEquals(Medals.SILVER, Medals.get(m, 3))
        m = Medals.raise(m, 3, Medals.GOLD)
        m = Medals.raise(m, 1, Medals.BRONZE)
        assertEquals("103", m)
        assertEquals(0, Medals.get(m, 2))
        assertEquals(0, Medals.get(m, 40))
        assertEquals(m, Medals.raise(m, 0, Medals.GOLD)) // there is no level 0
    }

    @Test fun whatAWinEarns() {
        assertEquals(Medals.GOLD, Medals.of(perfect = true, atPar = true, hinted = false))
        assertEquals(Medals.SILVER, Medals.of(perfect = true, atPar = true, hinted = true))
        assertEquals(Medals.SILVER, Medals.of(perfect = true, atPar = false, hinted = false))
        assertEquals(Medals.BRONZE, Medals.of(perfect = false, atPar = true, hinted = false))
    }

    /** Levels won before medals were kept have nothing on record: they count as bronze, the next level as nothing. */
    @Test fun olderWinsCountAsBronze() {
        val m = "3020"
        assertEquals(Medals.BRONZE, Medals.shown(m, 2, next = 7))
        assertEquals(Medals.BRONZE, Medals.shown(m, 6, next = 7))
        assertEquals(0, Medals.shown(m, 7, next = 7))
        assertArrayEquals(intArrayOf(4, 1, 1), Medals.counts(m, next = 7))
        assertArrayEquals(intArrayOf(0, 0, 0), Medals.counts("", next = 1))
    }
}
