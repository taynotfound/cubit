package com.cubit.game

import java.net.URLEncoder

/** A run someone shared: their cube and rules, and their taps to race as a ghost. */
class Challenge(val spec: LevelSpec, val full: Boolean, val mode: Difficulty, val name: String, val moves: List<LongArray>)

/**
 * Shareable links, with no server needed: cubit://challenge/<payload>, cubit://speedrun/<payload>, cubit://pack/<payload>
 * and cubit://friend/<code>, or the same through open.html (?c=, ?s=, ?pack=, ?f=, and ?look= for cubit://look/<code>, see Looks) for chat apps that
 * don't linkify custom schemes.
 * Payloads are fields joined by "_", lists by "~", numbers in base 36, and the free-text name always last, so it may
 * hold anything. [parseChallenge] and [parsePack] take the payload already URL-decoded (as Uri.lastPathSegment gives it).
 */
object Links {
    const val WEB = "https://taynotfound.github.io/cubit/open.html"
    /** Public profile pages (docs/u.html), by friend code. */
    const val PROFILE = "https://taynotfound.github.io/cubit/u.html"
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun challengePayload(c: Challenge): String {
        var prev = 0L
        val mv = c.moves.joinToString("~") { m -> val d = m[1] - prev; prev = m[1]; "${m[0].toString(36)}.${d.toString(36)}" }
        return listOf(if (c.spec.special) "2" else "1", c.spec.n, c.spec.maxLen, c.spec.seed.toString(36), if (c.full) 1 else 0, c.mode.ordinal, mv, enc(c.name)).joinToString("_")
    }

    fun parseChallenge(p: String): Challenge? = runCatching {
        val f = p.split("_", limit = 8)
        if (f.size != 8 || f[0] !in setOf("1", "2")) return null
        val spec = LevelSpec(f[1].toInt(), f[2].toInt(), f[3].toLong(36), special = f[0] == "2") // "1": from before bombs
        val mode = Difficulty.entries[f[5].toInt()]
        if (spec.n !in 2..18 || spec.maxLen !in 2..24) return null
        var t = 0L
        val moves = f[6].split("~").filter { it.isNotEmpty() }.take(2000).map { m -> val (a, d) = m.split("."); t += d.toLong(36).coerceAtLeast(0); longArrayOf(a.toLong(36), t) }
        Challenge(spec.copy(lap = mode == Difficulty.NIGHTMARE, hydra = mode == Difficulty.HYDRA), f[4] == "1", mode, f[7].take(16).ifBlank { tr("A friend") }, moves)
    }.getOrNull()

    /** version_day_seed_split~split~split_name. The day's run leaves the seed out and any other leaves the day out. */
    fun speedrunPayload(r: SpeedrunLink) = listOf("1", r.day ?: "", if (r.day == null) r.seed.toString(36) else "",
        r.splits.joinToString("~") { it.toString(36) }, enc(r.name)).joinToString("_")

    fun parseSpeedrun(p: String): SpeedrunLink? = runCatching {
        val f = p.split("_", limit = 5)
        if (f.size != 5 || f[0] != "1") return null
        val day = f[1].takeIf { it.isNotEmpty() }?.toInt()
        val splits = f[3].split("~").map { it.toLong(36) }
        if (splits.size != Speedrun.CUBES || splits.any { it !in 1..3_600_000L }) return null
        SpeedrunLink(day, day?.let { Speedrun.dailySeed(it) } ?: f[2].toLong(36), splits, f[4].take(16).ifBlank { tr("A friend") })
    }.getOrNull()

    /** A level is n.maxLen.seed, plus ".0" when it has no special arrows though it's big enough for them (a daily cube
     *  saved to My pack). Older versions read the first three fields and ignore the rest. */
    fun packPayload(name: String, levels: List<LevelSpec>) =
        "1_" + levels.joinToString("~") { "${it.n}.${it.maxLen}.${it.seed.toString(36)}" + if (it.special != LevelSpec(it.n, it.maxLen, it.seed).special) ".${if (it.special) 1 else 0}" else "" } + "_" + enc(name)

    fun parsePack(p: String): Pack? = runCatching {
        val f = p.split("_", limit = 3)
        if (f.size != 3 || f[0] != "1") return null
        val levels = f[1].split("~").take(30).map { s ->
            val g = s.split("."); val base = LevelSpec(g[0].toInt(), g[1].toInt(), g[2].toLong(36))
            if (g.size > 3) base.copy(special = g[3] == "1") else base
        }
        if (levels.isEmpty() || levels.any { it.n !in 2..18 || it.maxLen !in 2..24 }) return null
        Pack(f[2].take(24).ifBlank { tr("Shared pack") }, tr("Shared with you · {0} cubes", levels.size), levels)
    }.getOrNull()

    /** Friend codes are 8 hex digits; shown upper case, accepted with or without a dash. */
    fun cleanCode(s: String) = s.uppercase().filter { it in "0123456789ABCDEF" }.takeIf { it.length == 8 }
}

/**
 * The text that goes with a shared run, Wordle style: it reads fine pasted anywhere (chats, Mastodon, Discord) without
 * the picture. [head] names the cube ("Cubit daily #18"); [lives] is the mode's lives (0: no lives, so bumps show
 * instead); [streak] is shown when above 1. The link comes last, on its own line, so chat apps preview it.
 */
fun resultText(head: String, full: Boolean, taps: Int, par: Int, lives: Int, livesLeft: Int, mistakes: Int, secs: Int,
               score: Int, streak: Int, link: String): String {
    val what = if (full) tr("cleared") else tr("freed")
    val line1 = (if (taps == 1) tr("{0} 🟪 {1} in {2} tap (par {3})", head, what, taps, par) else tr("{0} 🟪 {1} in {2} taps (par {3})", head, what, taps, par)) + if (taps < par) tr(" ⭐ under par") else if (taps == par) " ⭐" else ""
    val health = if (lives > 0) "❤️".repeat(livesLeft.coerceIn(0, lives)) + "🖤".repeat((lives - livesLeft).coerceIn(0, lives))
        else (if (mistakes == 1) tr("💥 {0} bump", mistakes) else tr("💥 {0} bumps", mistakes))
    val line2 = listOfNotNull(health, "⏱ %d:%02d".format(secs / 60, secs % 60), tr("{0} pts", score),
        if (streak > 1) tr("🔥 {0}-day streak", streak) else null).joinToString(" · ")
    return "$line1\n$line2\n$link"
}

/** Puts "Add me on Cubit: CODE" above the link (the last line), so the link still comes last for chat previews. */
fun withFriendCode(text: String, code: String?): String {
    if (code == null) return text
    val lines = text.lines()
    return (lines.dropLast(1) + tr("Add me on Cubit: {0}", code) + lines.last()).joinToString("\n")
}

/**
 * One version's notes from CHANGELOG.md (bundled as an asset): its "- " lines, markdown links reduced to their text.
 * Empty if the version isn't there. **Bold** is kept for the sheet to style.
 */
fun whatsNew(changelog: String, version: String): List<String> {
    val lines = changelog.lines()
    val start = lines.indexOfFirst { it.startsWith("## $version ") || it == "## $version" }
    if (start < 0) return emptyList()
    return lines.drop(start + 1).takeWhile { !it.startsWith("## ") }.filter { it.startsWith("- ") }
        .map { it.removePrefix("- ").replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1") }
}

/**
 * Every version's notes since [seen], newest first: what an update shows. Without a [seen] (installs from before 1.7
 * didn't keep one) it goes back to the latest x.y.0, so a jump from 1.6 to 1.7.1 still shows all of 1.7.
 */
fun whatsNewSince(changelog: String, current: String, seen: String?): List<Pair<String, List<String>>> {
    val versions = changelog.lines().filter { it.startsWith("## ") }.map { it.removePrefix("## ").substringBefore(" ") }
    val from = versions.indexOf(current).takeIf { it >= 0 } ?: return emptyList()
    val out = ArrayList<Pair<String, List<String>>>()
    for (v in versions.drop(from)) {
        if (v == seen) break
        out.add(v to whatsNew(changelog, v))
        if (seen == null && v.endsWith(".0")) break
    }
    return out.filter { it.second.isNotEmpty() }
}

/** The notes without those about Ko-fi: the Play build mustn't point to outside payments. */
/** A changelog line that opens with a **bold headline**: the headline, the rest, and the little cube to show beside it. */
data class Headline(val title: String, val detail: String, val cube: String?)

/** Null for a line with no headline. The cube is named by a comment GitHub doesn't show: `<!-- cube:HYDRA -->`, a
 *  [Lesson]'s name or a [Form]'s key. */
fun changeHeadline(line: String): Headline? {
    val m = Regex("^\\*\\*(.+?)\\*\\*[:,.]?\\s*(.*)$").find(withoutTags(line)) ?: return null
    return Headline(m.groupValues[1], m.groupValues[2].replace("**", "").replaceFirstChar { it.uppercase() },
        Regex("<!-- cube:(\\w+) -->").find(line)?.groupValues?.get(1))
}
fun withoutTags(line: String) = line.replace(Regex("\\s*<!--.*?-->"), "")

fun withoutKoFi(notes: List<String>) = notes.filter { "ko-fi" !in it.lowercase() }
