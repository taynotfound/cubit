package com.cubit.game

import java.util.Calendar
import java.util.TimeZone

/** A year in Cubit, from what this phone kept. Cubit 1.0 came out in November 2026, so 2026's covers everything. */
class Wrapped(
    val year: Int, val wins: Int, val arrows: Int, val dailies: Int, val bestStreak: Int, val level: Int, val badges: Int,
    val parWins: Int, val favouriteMode: String?, val fastest: Pair<String, Long>?, val topScore: Pair<String, Int>?,
    val adventDoors: Int, val endlessBest: Int, val secondsSolving: Int, val players: Int,
)

object WrappedYear {
    /** Which year's recap shows on [day] (days since 1970, UTC): from 10 December to 15 January, else none. */
    fun season(day: Int): Int? {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = day * 86_400_000L }
        val y = c.get(Calendar.YEAR); val m = c.get(Calendar.MONTH); val d = c.get(Calendar.DAY_OF_MONTH)
        return when {
            m == Calendar.DECEMBER && d >= 10 -> y
            m == Calendar.JANUARY && d <= 15 -> y - 1
            else -> null
        }
    }

    /** First and last day (days since 1970) of [year]. */
    fun days(year: Int): IntRange {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(year, Calendar.JANUARY, 1) }
        val first = (c.timeInMillis / 86_400_000L).toInt()
        c.set(year + 1, Calendar.JANUARY, 1)
        return first until (c.timeInMillis / 86_400_000L).toInt()
    }

    /** The recap's big numbers, in order: (label, value). Empty ones are left out. */
    fun lines(w: Wrapped): List<Pair<String, String>> = buildList {
        add(tr("Cubes cleared") to "%,d".format(I18n.locale, w.wins))
        add(tr("Arrows freed") to "%,d".format(I18n.locale, w.arrows))
        if (w.dailies > 0) add(tr("Daily cubes") to "${w.dailies}")
        if (w.bestStreak > 1) add(tr("Best streak") to tr("{0} days", w.bestStreak))
        add(tr("Player level") to tr("LV {0}", w.level))
        if (w.parWins > 0) add(tr("Wins on par") to "${w.parWins}")
        w.favouriteMode?.let { add(tr("Favourite mode") to tr(it)) }
        w.fastest?.let { (_, ms) -> add(tr("Fastest win") to "%d:%02d.%d".format(ms / 60000, ms / 1000 % 60, ms / 100 % 10)) }
        w.topScore?.let { (_, sc) -> add(tr("Top score") to "%,d".format(I18n.locale, sc)) }
        if (w.endlessBest > 0) add(tr("Endless record") to tr("{0} cubes", w.endlessBest))
        if (w.adventDoors > 0) add(tr("Advent doors") to tr("{0} of {1}", w.adventDoors, Advent.DOORS))
        if (w.badges > 0) add(tr("Badges") to "${w.badges}")
        if (w.secondsSolving >= 60) add(tr("Time solving") to if (w.secondsSolving >= 3600) tr("%dh %02dm").format(w.secondsSolving / 3600, w.secondsSolving % 3600 / 60) else tr("{0} min", w.secondsSolving / 60))
    }

    /** One line to go with the picture. */
    fun shareText(w: Wrapped, link: String) = tr("My {0} in Cubit 🟪 {1} cubes cleared, ", w.year, "%,d".format(I18n.locale, w.wins)) +
        tr("{0} arrows freed", "%,d".format(I18n.locale, w.arrows)) + (if (w.bestStreak > 1) tr(", best streak {0} days 🔥", w.bestStreak) else "") +
        tr(". What was yours?\n#CubitWrapped\n{0}", link)
}
