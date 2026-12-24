package com.cubit.game

// The campaign as a line with stations, and three goals a day. Kept apart from Prefs.kt, which needs Android to
// load, so the tests can run these on a plain JVM.

/** A stop on the campaign line. Winning [level] arrives there. Every fourth stop is an interchange. */
class Station(val index: Int, val level: Int, val name: String, val interchange: Boolean) {
    /** Hints handed over on arrival. */
    val hints get() = if (interchange) 2 else 1
    /** What arriving earns, as it reads on a sign. */
    val reward get() = if (interchange) "+2 hints and a streak freeze" else "+1 hint"
}

object Line {
    /** Levels from one station to the next. */
    const val LEG = 5
    private const val INTERCHANGE_EVERY = 4

    // Every fourth name is an interchange, so those are the grander ones.
    private val NAMES = listOf(
        "Harbour", "Mill Lane", "Old Town", "Kingsbridge Junction",
        "Riverside", "Market Square", "Northgate", "Central",
        "Foundry Road", "Elm Park", "Canal Street", "Four Corners",
        "Quarry Hill", "Lantern Row", "Weavers Yard", "Exchange",
        "Saltmarsh", "Ferry Lane", "Abbey Fields", "Union Square",
        "Copper Works", "Greenway", "Tanners Bridge", "Parkside Interchange",
        "Lighthouse", "Orchard Road", "Stonegate", "Grand Arcade",
        "Windmill Hill", "Brewery Quay", "Clocktower", "Summit",
        "Foxglove", "Tidewater", "Ironbridge", "Meridian",
        "Observatory", "Glasshouse", "Signal Hill", "Crown Gate",
        "Whitewater", "Long Acre", "Starling Wood", "Seven Arches",
        "Cinder Path", "Highfield", "Moorland", "Terminus",
    )

    /** The [index]th station, counting from 1. The campaign never ends, so past the last name the line goes round again. */
    fun station(index: Int): Station {
        val i = index.coerceAtLeast(1) - 1
        val lap = i / NAMES.size
        val name = NAMES[i % NAMES.size] + if (lap > 0) " ${lap + 1}" else ""
        return Station(i + 1, (i + 1) * LEG, name, (i + 1) % INTERCHANGE_EVERY == 0)
    }

    /** The station that [level], the next one to play, is heading for. */
    fun next(level: Int) = station((level.coerceAtLeast(1) - 1) / LEG + 1)

    /** The station a win on [level] arrives at, or null between stations. */
    fun arrival(level: Int) = if (level > 0 && level % LEG == 0) station(level / LEG) else null

    /** How many levels of the current leg are already won, 0 until [LEG] - 1, with [level] the next one to play. */
    fun done(level: Int) = (level.coerceAtLeast(1) - 1) % LEG
}

/** Where a round was played, as far as the day's goals care. */
enum class RoundKind { CAMPAIGN, DAILY, WEEKLY, ENDLESS, PACK, ARCHIVE, CUSTOM, OTHER }

/** What a finished round did. A lost round still counts its arrows and its combo. */
class RoundFacts(val won: Boolean, val cleared: Int, val perfect: Boolean, val combo: Int, val hinted: Boolean, val kind: RoundKind)

/** Where a goal sends you when it isn't something the next level does anyway. */
enum class GoalPlace { ENDLESS, PACKS, ARCHIVE, CUSTOM }

/**
 * A small thing to do today. [gain] is what one round adds toward [target]; with [best] the goal is about a single
 * round, so progress is the best round so far rather than a running sum.
 */
enum class Goal(val text: String, val target: Int, val best: Boolean = false, val place: GoalPlace? = null, val gain: (RoundFacts) -> Int) {
    // Done by simply playing.
    ARROWS_60("Clear 60 arrows", 60, gain = { it.cleared }),
    WINS_2("Win 2 cubes", 2, gain = { if (it.won) 1 else 0 }),
    ARROWS_120("Clear 120 arrows", 120, gain = { it.cleared }),
    CAMPAIGN("Win a campaign level", 1, gain = { if (it.won && it.kind == RoundKind.CAMPAIGN) 1 else 0 }),
    // Done by playing well.
    PERFECT("Win a cube without a bump", 1, gain = { if (it.won && it.perfect) 1 else 0 }),
    COMBO_8("Clear 8 arrows in one combo", 8, best = true, gain = { it.combo }),
    NO_HINT_2("Win 2 cubes without a hint", 2, gain = { if (it.won && !it.hinted) 1 else 0 }),
    ONE_CUBE_30("Clear 30 arrows in one cube", 30, best = true, gain = { it.cleared }),
    // Done somewhere else in the game.
    ENDLESS_2("Clear 2 cubes in an endless run", 2, place = GoalPlace.ENDLESS, gain = { if (it.won && it.kind == RoundKind.ENDLESS) 1 else 0 }),
    PACK("Win a puzzle pack cube", 1, place = GoalPlace.PACKS, gain = { if (it.won && it.kind == RoundKind.PACK) 1 else 0 }),
    ARCHIVE("Solve a past daily cube", 1, place = GoalPlace.ARCHIVE, gain = { if (it.won && it.kind == RoundKind.ARCHIVE) 1 else 0 }),
    CUSTOM("Win a custom cube", 1, place = GoalPlace.CUSTOM, gain = { if (it.won && it.kind == RoundKind.CUSTOM) 1 else 0 });
}

object Goals {
    /** XP for each goal. All three in a day also earn [HINTS]. */
    const val XP = 50
    const val HINTS = 1

    private val PLAY = listOf(Goal.ARROWS_60, Goal.WINS_2, Goal.ARROWS_120, Goal.CAMPAIGN)
    private val SKILL = listOf(Goal.PERFECT, Goal.COMBO_8, Goal.NO_HINT_2, Goal.ONE_CUBE_30)
    private val ELSEWHERE = listOf(Goal.ENDLESS_2, Goal.PACK, Goal.ARCHIVE, Goal.CUSTOM)

    /** The three goals of UTC day [day]: one from each group, the same for everyone, never the same two days running. */
    fun forDay(day: Int): List<Goal> {
        val d = Math.floorMod(day, 1 shl 20)
        return listOf(PLAY[d % PLAY.size], SKILL[(d * 3 + 1) % SKILL.size], ELSEWHERE[(d + d / ELSEWHERE.size) % ELSEWHERE.size])
    }

    /** [progress] after a round, one number per goal, never past its target. */
    fun advance(goals: List<Goal>, progress: IntArray, f: RoundFacts) = IntArray(goals.size) { i ->
        val g = goals[i]; val had = progress.getOrElse(i) { 0 }
        (if (g.best) maxOf(had, g.gain(f)) else had + g.gain(f)).coerceAtMost(g.target)
    }

    fun done(goals: List<Goal>, progress: IntArray) = goals.indices.count { progress.getOrElse(it) { 0 } >= goals[it].target }
}
