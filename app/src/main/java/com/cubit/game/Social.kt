package com.cubit.game

/** Something a friend did this week: a verified run, or a new player level. */
data class FeedItem(val code: String, val name: String, val kind: String, val label: String, val score: Int, val ms: Long, val level: Int, val at: Long)

/** Everything GET /v1/me/friends returns. */
class FriendSync(val friends: Set<String>, val requests: List<FriendRequest>, val feed: List<FeedItem>)

data class LeagueRow(val name: String, val level: Int, val xp: Int, val code: String, val me: Boolean, val dev: Boolean = false)

/** This week's league: [tier] in [tiers], the caller's group ranked by XP this week, and how last week ended. */
class LeagueState(val week: Int, val tier: Int, val tiers: List<String>, val ends: Long, val move: Int, val players: List<LeagueRow>,
                  val lastWeek: Int = 0, val lastRank: Int = 0, val lastOf: Int = 0, val lastMove: String = "", val lastTier: Int = 0)

/** "just now", "5 min ago", "3 h ago", "2 days ago". */
fun timeAgo(at: Long, now: Long): String {
    val s = (now - at).coerceAtLeast(0)
    return when {
        s < 60 -> tr("just now")
        s < 3600 -> tr("{0} min ago", s / 60)
        s < 86_400 -> tr("{0} h ago", s / 3600)
        s < 2 * 86_400 -> tr("yesterday")
        else -> tr("{0} days ago", s / 86_400)
    }
}

/** One line of the friend feed, without the name: "solved Daily 2026-11-26 in 1:42 · 1,840 pts", "reached LV 7". */
fun feedText(f: FeedItem): String = when (f.kind) {
    "level" -> tr("reached LV {0}", f.level)
    else -> tr("cleared {0}", f.label.takeIf { it.isNotEmpty() }?.let { trLabel(it) } ?: tr("a cube")) + (if (f.ms > 0) tr(" in %d:%02d").format(f.ms / 60000, f.ms / 1000 % 60) else "") +
        if (f.score > 0) tr(" · %,d pts").format(I18n.locale, f.score) else ""
}

/** Time left until [ends] (unix seconds): "3d 4h", "5h 12m", "12m". */
fun timeLeft(ends: Long, now: Long): String {
    val s = (ends - now).coerceAtLeast(0)
    val d = s / 86_400; val h = s % 86_400 / 3600; val m = s % 3600 / 60
    return when { d > 0 -> "${d}d ${h}h"; h > 0 -> "${h}h ${m}m"; else -> "${m}m" }
}

/** Ranked players needed for Road to 1,000; the server sends its own goal, this is the fallback. */
const val PLAYER_GOAL = 1000

/** A cube someone published from the cube maker (GET /v1/cubes). */
data class CommunityCube(val id: String, val title: String, val author: String, val spec: LevelSpec, val arrows: Int, val par: Int,
                         val likes: Int, val wins: Int, val liked: Boolean, val won: Boolean, val mine: Boolean,
                         /** "" live, "testing" (waiting for its maker's playtest), "review" (a moderator's), "hidden" (reported). */
                         val state: String = "", val featured: Boolean = false, val authorMs: Long = 0,
                         /** Average difficulty vote, 1 easy … 3 hard, from [votes] players who cleared it; yours is [myRating]. */
                         val rating: Double = 0.0, val votes: Int = 0, val myRating: Int = 0, val dev: Boolean = false)

/** How a cube's difficulty votes read: "" with none. */
fun feel(rating: Double) = when { rating <= 0.0 -> ""; rating < 1.67 -> tr("easy"); rating < 2.34 -> tr("just right"); else -> tr("hard") }

/** The developer's friend code (Tay, who made Cubit): shown in Ranks → Friends and in About so players can add them. */
const val DEV_CODE = "18B72243"
const val DEV_NAME = "Tay"

/** One page of community cubes, and how many there are in all. */
class CubePage(val cubes: List<CommunityCube>, val total: Int, val page: Int, val size: Int)

/** The cube maker's sliders: sizes and arrow lengths a published cube may have (the server checks the same). */
val MAKER_SIZES = 5..18
val MAKER_LENGTHS = 3..16
