package com.cubit.game

// The campaign as a climb through cube sizes, and three goals a day. Kept apart from Prefs.kt, which needs Android
// to load, so the tests can run these on a plain JVM.

/**
 * What the campaign is heading for next: the cube's next size or, once it's full size, the next star. Winning
 * [level] reaches it. [star] is 0 for a size.
 */
class Milestone(val level: Int, val size: Int, val star: Int, val big: Boolean) {
    val name get() = if (star > 0) tr("Star {0}", star) else "$size×$size"
    /** Hints handed over on reaching it. A big one also brings a streak freeze. */
    val hints get() = if (big) 2 else 1
    val reward get() = if (big) tr("+2 hints and a streak freeze") else tr("+1 hint")
}

/** One cube size of the campaign and the levels played on it. The last size has no [last] level: it goes on. */
class SizeStep(val size: Int, val first: Int, val last: Int?)

object Climb {
    /** At full size, a star every this many levels. */
    const val STAR_LEG = 5
    private const val BIG_STAR_EVERY = 4

    /** Every cube size the campaign passes through, smallest first, read off [specForLevel] so the two can't drift apart. */
    val sizes: List<SizeStep> by lazy {
        val firsts = ArrayList<Pair<Int, Int>>()
        for (level in 1..400) { val n = specForLevel(level).n; if (firsts.isEmpty() || firsts.last().first != n) firsts.add(n to level) }
        firsts.mapIndexed { i, (n, first) -> SizeStep(n, first, firsts.getOrNull(i + 1)?.second?.minus(1)) }
    }
    val maxSize get() = sizes.last().size
    /** The first level on the full-size cube. */
    val full get() = sizes.last().first

    private fun step(level: Int) = sizes.last { it.first <= level.coerceAtLeast(1) }

    /** What [level], the next one to play, is heading for. */
    fun next(level: Int): Milestone {
        val lv = level.coerceAtLeast(1); val st = step(lv)
        if (st.last != null) {
            val size = sizes[sizes.indexOf(st) + 1].size
            return Milestone(st.last, size, 0, size == maxSize || size == (sizes.first().size + maxSize) / 2)
        }
        val star = (lv - full) / STAR_LEG + 1
        return Milestone(full + star * STAR_LEG - 1, maxSize, star, star % BIG_STAR_EVERY == 0)
    }

    /** What a win on [level] reaches, or null in between. */
    fun arrival(level: Int) = next(level).takeIf { it.level == level }

    /** The first level of the stretch [level] is on: its cube size or, at full size, its run-up to the next star. */
    fun legStart(level: Int): Int {
        val lv = level.coerceAtLeast(1); val st = step(lv)
        return if (st.last != null) st.first else full + (lv - full) / STAR_LEG * STAR_LEG
    }
    fun legLength(level: Int) = next(level).level - legStart(level) + 1
    /** How many levels of that stretch are already won, with [level] the next one to play. */
    fun done(level: Int) = level.coerceAtLeast(1) - legStart(level)

    /** Stars earned so far, with [level] the next one to play. */
    fun stars(level: Int) = ((level - full) / STAR_LEG).coerceAtLeast(0)
}

/**
 * A medal for every campaign level, the best win so far: bronze for a win, silver for one without a bump, gold for one
 * without a bump or a hint in par taps. Kept as one character a level ("1320…": level 1 bronze, level 2 gold…), with 0
 * for a level that has none on record.
 */
object Medals {
    const val BRONZE = 1
    const val SILVER = 2
    const val GOLD = 3

    fun of(perfect: Boolean, atPar: Boolean, hinted: Boolean) = if (perfect && atPar && !hinted) GOLD else if (perfect) SILVER else BRONZE

    fun get(marks: String, level: Int) = marks.getOrNull(level - 1)?.let { it - '0' }?.takeIf { it in BRONZE..GOLD } ?: 0

    /** [marks] with [level]'s medal raised to [medal]. A medal never goes down. */
    fun raise(marks: String, level: Int, medal: Int): String {
        if (level < 1 || medal <= get(marks, level)) return marks
        return marks.padEnd(level, '0').let { it.substring(0, level - 1) + ('0' + medal) + it.substring(level) }
    }

    /** The medal a level shows. One won before medals were kept has nothing on record and counts as bronze. */
    fun shown(marks: String, level: Int, next: Int) = get(marks, level).let { if (it == 0 && level < next) BRONZE else it }

    /** How many bronze, silver and gold medals there are, with [next] the next level to play. */
    fun counts(marks: String, next: Int) = IntArray(3).also { n -> for (l in 1 until next) n[shown(marks, l, next) - 1]++ }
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
enum class Goal(private val en: String, val target: Int, val best: Boolean = false, val place: GoalPlace? = null, val gain: (RoundFacts) -> Int) {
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

    val text get() = tr(en)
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
