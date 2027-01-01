package com.cubit.game

// When the result sheet may ask for something: a coffee (in the Play build, a rating instead), how Cubit is so far, or how hard a level felt. Kept apart
// from the screens so the tests can run it on a plain JVM.

enum class Ask { KOFI, RATE, MOOD, LEVEL }

/** What has been asked so far. Days are UTC days; [NEVER] for never. */
class AskState(
    /** The last day a coffee was asked for, and whether the player said not to (or that they've chipped in). No build
     *  asks for both, so a rating goes by the same three. */
    val koFiDay: Int = NEVER, val koFiOff: Boolean = false,
    /** The first ask, at [Asks.FIRST_KOFI] wins, has been. */
    val koFiFirst: Boolean = false,
    val moodDay: Int = NEVER,
    val levelDay: Int = NEVER, val levelsAsked: Set<String> = emptySet(),
) { companion object { const val NEVER = -100_000 } }

/** The round that just ended. [moment]: something to be proud of (a finished series, a full-size star). [level]: the
 *  campaign level it was, if any. [online]: global rankings are on; with them off nothing is asked that would be sent. */
class AskRound(val won: Boolean, val solved: Int, val moment: Boolean, val level: Int?, val online: Boolean, val donate: Boolean, val rate: Boolean = false)

object Asks {
    const val FIRST_KOFI = 20
    const val KOFI_GAP = 60
    /** Days between asking for money and asking for anything else, whichever came first. */
    const val APART = 7
    const val MOOD_AT = 10
    /** The levels the difficulty question is about. Mirrors voteLevels in server/feedback.go. */
    val LEVELS = 1..12
    /** Only one finished level in four asks, or every answer would be about level 1: a player is asked once a day. */
    const val LEVEL_CHANCE = 0.25f

    /** What to ask on this result sheet, or null: one thing at most, and never money after a loss. [roll] is 0 to 1. */
    fun pick(s: AskState, r: AskRound, today: Int, roll: Float): Ask? {
        val asked = maxOf(s.moodDay, s.levelDay)
        val favour = if (r.rate) Ask.RATE else Ask.KOFI
        val koFi = (r.donate || r.rate) && r.won && !s.koFiOff && today - s.koFiDay >= KOFI_GAP && today - asked >= APART
        if (koFi && (r.moment || r.solved % 100 == 0 && r.solved > 0)) return favour
        val quiet = r.online && today - s.koFiDay >= APART && asked != today
        if (quiet && r.won && s.moodDay == AskState.NEVER && r.solved >= MOOD_AT) return Ask.MOOD
        if (koFi && !s.koFiFirst && r.solved >= FIRST_KOFI) return favour
        if (quiet && r.level != null && r.level in LEVELS && "${r.level}" !in s.levelsAsked && roll < LEVEL_CHANCE) return Ask.LEVEL
        return null
    }
}
