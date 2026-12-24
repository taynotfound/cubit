package com.cubit.game

import java.util.Calendar
import java.util.TimeZone

/**
 * The monthly series: ten cubes a month with one idea behind them, the same for everyone. The first opens on the
 * 1st (UTC) and another every three days, so there is something new all month; missed ones stay open until the month
 * ends. December has the advent calendar instead. Finishing all ten earns the month's stamp.
 */
object Series {
    const val CUBES = 10
    const val EVERY_DAYS = 3

    /** What a month's cubes have in common. [spec] is cube [i] (1–10) of that kind; they grow as the month goes on. */
    enum class Kind(private val titleEn: String, private val aboutEn: String) {
        SHORT_HOPS("Short hops", "Short, stubby arrows, packed tight."),
        LONG_LINES("Long lines", "Few arrows, each one winding half round the cube."),
        FULL_HOUSE("Full house", "Bombs, two-way arrows and wormholes from the first cube on."),
        POCKET("Pocket cubes", "Small cubes with the pink arrow buried deep."),
        GIANTS("Giants", "Big cubes. Take your time.");

        val title get() = tr(titleEn)
        val about get() = tr(aboutEn)
    }

    class Month(val year: Int, val month: Int, /** Cubes open so far, 1–10. */ val open: Int, val kind: Kind) {
        /** 202701 for January 2027: what a month's progress is stored under. */
        val id get() = year * 100 + month
        /** The month in English, as the round's label carries it ("January series 3"). [title] is what a screen shows. */
        val name: String get() = MONTHS[month - 1]
        val title get() = tr(name)
    }

    val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    /** The series running on [day] (days since 1970, UTC), or null in December. */
    fun on(day: Int): Month? {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = day * 86_400_000L }
        val y = c.get(Calendar.YEAR); val m = c.get(Calendar.MONTH) + 1; val d = c.get(Calendar.DAY_OF_MONTH)
        if (m == 12) return null
        return Month(y, m, minOf(CUBES, 1 + (d - 1) / EVERY_DAYS), kindOf(y, m))
    }

    /** Months take the kinds in turn, eleven a year, so the same month has a different kind the year after. */
    fun kindOf(year: Int, month: Int) = Kind.entries[(year * 11 + month - 1) % Kind.entries.size]

    /** The day of the month cube [i] opens on: 1, 4, 7, … 28. */
    fun opensOn(i: Int) = 1 + (i - 1) * EVERY_DAYS

    /** Cube [i] (1–10) of the month [id]. Everyone's phone builds the same one. */
    fun spec(id: Int, kind: Kind, i: Int): LevelSpec {
        val seed = id * 1_000_003L + i * 15_485_863L + 4_211
        return when (kind) {
            Kind.SHORT_HOPS -> LevelSpec(9 + i / 2, 3 + i / 5, seed, special = false)
            Kind.LONG_LINES -> LevelSpec(10 + i / 2, 12 + i / 3, seed, special = false)
            Kind.FULL_HOUSE -> LevelSpec(11 + i / 2, 8 + i / 3, seed, special = true)
            Kind.POCKET -> LevelSpec(5 + i / 3, 4 + i / 4, seed, special = false)
            Kind.GIANTS -> LevelSpec(minOf(18, 13 + i / 2), 10 + i / 3, seed)
        }
    }

    /** "Cube 3 is open", "All 10 done", for the home card. */
    fun status(open: Int, done: Set<Int>): String = when {
        done.size >= CUBES -> tr("All {0} done · stamp earned", CUBES)
        (1..open).all { it in done } -> if (open >= CUBES) tr("All {0} done · stamp earned", CUBES) else tr("Cube {0} done · more to come", open)
        else -> {
            val todo = (1..open).count { it !in done }
            if (open !in done) tr("Cube {0} is open", open) + (if (todo > 1) tr(" · {0} to catch up", todo - 1) else "")
            else (if (todo == 1) tr("{0} cube to catch up", todo) else tr("{0} cubes to catch up", todo))
        }
    }
}
