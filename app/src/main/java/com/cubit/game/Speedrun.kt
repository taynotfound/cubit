package com.cubit.game

/** A speedrun someone shared: their three cubes, how long each took them, and their name. [day]: it was that day's run. */
class SpeedrunLink(val day: Int?, val seed: Long, val splits: List<Long>, val name: String)

/**
 * A speedrun: three 10×10 cubes in a row on one clock. The rules are the same whatever mode is set: free the pink
 * arrow, no lives, no hints, and a bump costs [BUMP_MS] instead. Today's three are the same for everyone; a run of
 * your own gets random ones. With global rankings on, today's times go to the day's board: the server builds the same cubes,
 * replays the taps and works out the time itself (server/speedrun.go; change both together).
 */
class Speedrun(/** Today's run: days since 1970 (UTC). Null for random cubes. */ val day: Int?, val seed: Long,
               /** The friend's run being raced, on the same cubes. */ val rival: SpeedrunLink? = null) {
    val specs = List(CUBES) { spec(seed, it) }
    /** What the clock read as each cube was done, bumps included. */
    private val marks = ArrayList<Long>()
    /** Ended by leaving the app: nothing of it starts or counts any more. */
    var over = false
    var bumps = 0
    /** The server's id for the run, once it knows of it (today's run, with global rankings on). */
    var id: String? = null
    /** Each finished cube's taps, as [arrow, ms]: the clock runs on from cube to cube, without the seconds for bumps. */
    val taps = ArrayList<List<LongArray>>()
    /** XP from the day's goals its cubes completed, and those goals. */
    val goals = ArrayList<Goal>()
    var xp = 0

    /** The cube being played, from 0. */
    val cube get() = marks.size
    val done get() = marks.size == CUBES
    val totalMs get() = marks.lastOrNull() ?: 0L
    /** How long each finished cube took. */
    val splits get() = marks.mapIndexed { i, m -> m - (if (i == 0) 0L else marks[i - 1]) }

    /** What the friend's clock read after cube [k]. */
    fun rivalMs(k: Int) = rival?.splits?.take(k + 1)?.sum()
    /** How far behind the friend a clock of [ms] after cube [k] is; negative when ahead. In whole tenths, as both times are shown. */
    fun behind(k: Int, ms: Long) = rivalMs(k)?.let { (ms / 100 - it / 100) * 100 }

    fun finishCube(clockMs: Long) { if (!done) marks.add(clockMs) }

    companion object {
        const val CUBES = 3
        const val SIZE = 10
        const val BUMP_MS = 5_000L

        /** Like level 1's cubes: short arrows and nothing special on them. */
        fun spec(seed: Long, k: Int) = LevelSpec(SIZE, 8, seed + k * 7_777L, special = false)
        fun dailySeed(day: Int) = day * 4_000_037L + 11

        /** "1:42.3": tenths cut off, not rounded, as a stopwatch shows them. */
        fun time(ms: Long) = "${ms / 60_000}:%02d.%d".format(ms / 1000 % 60, ms / 100 % 10)
        /** A gap in seconds: "3.2". */
        fun gap(ms: Long) = "${ms / 1000}.${ms / 100 % 10}"
    }
}
