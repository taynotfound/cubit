package com.cubit.game

import org.json.JSONArray
import org.json.JSONObject
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View

// The character of the game: jokes, announcements, the story, the bosses. You → Fun switches each of them off, and
// none of it touches the rules, the cubes or what a ranked run sends.

/**
 * The written part, in the player's language: assets/fun/de.txt and so on. Jokes don't survive a word-for-word
 * translation, so every language has its own, as many as it likes. A "[name]" line starts a section, then it's one
 * line each. The story is "level|title|text" (\n: a new line), with the same levels in every language.
 */
object Fun {
    private var lang = ""
    private var sections: Map<String, List<String>> = emptyMap()

    fun init(ctx: Context) {
        if (lang == I18n.lang) return
        lang = I18n.lang
        sections = runCatching { ctx.assets.open("fun/$lang.txt").bufferedReader().useLines { parse(it) } }.getOrDefault(emptyMap())
    }

    fun parse(lines: Sequence<String>): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>(); var at: MutableList<String>? = null
        for (l in lines.map { it.trim() }) when {
            l.isEmpty() || l.startsWith("//") -> {}
            l.startsWith("[") && l.endsWith("]") -> at = out.getOrPut(l.substring(1, l.length - 1)) { ArrayList() }
            else -> at?.add(l)
        }
        return out
    }

    fun lines(section: String) = sections[section] ?: emptyList()
    fun line(section: String) = lines(section).randomOrNull()
    val story get() = lines("story").mapNotNull { Chapter.of(it) }
}

/** One page of the story, told before level [level] starts. */
class Chapter(val level: Int, val title: String, val text: String) {
    companion object {
        fun of(line: String) = line.split("|", limit = 3).takeIf { it.size == 3 }?.let { (l, t, x) -> l.toIntOrNull()?.let { Chapter(it, t, x.replace("\\n", "\n")) } }

        /** The page to tell before [level]: the newest one reached and not [seen] yet (the last level told). Someone who
         *  gets the story halfway up starts at the newest and can read back. Boss pages need the bosses. */
        fun next(all: List<Chapter>, level: Int, seen: Int, bosses: Boolean) =
            all.lastOrNull { it.level <= level && (bosses || !Boss.isBoss(it.level)) }?.takeIf { it.level > seen && (it.level == level || !Boss.isBoss(it.level)) }
    }
}

/** Every 25th campaign level: the same cube as ever, with someone meddling. */
enum class Boss(private val ruleEn: String, val restless: Boolean = false, val disguise: Boolean = false, val dark: Boolean = false) {
    RESTLESS("The cube won't hold still. Hold an arrow, or keep a finger on the cube, to stop it.", restless = true),
    DISGUISE("The pink arrow is painted like the rest. The paint comes off once half the cube is clear, or its way out is.", disguise = true),
    DARK("The lights are out. Only the side facing you is lit.", dark = true),
    ALL("The lights are out, and the pink arrow is painted like the rest until half the cube is clear, or its way out is.", disguise = true, dark = true);

    val rule get() = tr(ruleEn)

    companion object {
        const val EVERY = 25
        const val HINTS = 2
        fun isBoss(level: Int) = level > 0 && level % EVERY == 0
        /** [still]: animations are off, so nothing turns by itself. [marked]: the player needs the pink arrow marked, so
         *  it isn't hidden. [glass]: Clean's see-through cube has no lights to put out. */
        fun of(level: Int, still: Boolean = false, marked: Boolean = false, glass: Boolean = false): Boss? {
            if (!isBoss(level)) return null
            val b = entries[(level / EVERY - 1) % entries.size]
            fun fits(x: Boss) = !(x.restless && still) && !(x.disguise && marked) && !(x.dark && glass)
            return if (fits(b)) b else entries.firstOrNull { fits(it) }
        }
    }
}

/** How arrows leave. Each one past the first opens with gold medals. */
enum class ExitStyle(private val titleEn: String, val golds: Int) {
    SLIDE("Slide", 0), TRAIN("Train", 3), PLANE("Paper plane", 8), SPARKS("Sparks", 15);
    val title get() = tr(titleEn)
}

/** Days with a surprise, by the phone's own calendar. */
enum class Season { NONE, NEW_YEAR, APRIL;
    companion object {
        fun now(): Season {
            val c = java.util.Calendar.getInstance().apply { timeInMillis = wallClock() }
            val m = c.get(java.util.Calendar.MONTH) + 1; val d = c.get(java.util.Calendar.DAY_OF_MONTH)
            return if (m == 12 && d == 31 || m == 1 && d == 1) NEW_YEAR else if (m == 4 && d == 1) APRIL else NONE
        }
    }
}

/** The loading screen's little show, one of three: a train passing, a cube being tiled, an arrow going round in circles. */
class LoaderView(ctx: Context, private val ink: Int, private val accent: Int, private val quiet: Int, private val scene: Int = (0..2).random()) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val started = SystemClock.uptimeMillis()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(c: Canvas) {
        val t = (SystemClock.uptimeMillis() - started) / 1000f
        when (scene) { 0 -> train(c, t); 1 -> tiles(c, t); else -> circles(c, t) }
        postInvalidateOnAnimation()
    }

    private fun train(c: Canvas, t: Float) {
        val u = height / 6f; val y = height * 0.62f
        p.style = Paint.Style.STROKE; p.strokeWidth = u * 0.14f; p.color = quiet
        c.drawLine(0f, y + u * 0.75f, width.toFloat(), y + u * 0.75f, p)
        var s = 0f; while (s < width) { c.drawLine(s, y + u * 0.75f, s - u * 0.3f, y + u * 1.15f, p); s += u * 0.9f }
        p.style = Paint.Style.FILL
        val len = u * 9f; val x = (t * width * 0.75f) % (width + len) // the engine's nose
        for (k in 0 until 4) {
            val r = x - k * u * 2.2f
            p.color = if (k == 0) PINK else ink
            c.drawRoundRect(r - u * 2f, y - u * 0.8f, r, y + u * 0.5f, u * 0.3f, u * 0.3f, p)
            p.color = accent
            c.drawRect(r - u * 1.6f, y - u * 0.5f, r - u * 1.15f, y - u * 0.05f, p); c.drawRect(r - u * 0.85f, y - u * 0.5f, r - u * 0.4f, y - u * 0.05f, p)
            p.color = quiet
            c.drawCircle(r - u * 1.5f, y + u * 0.55f, u * 0.22f, p); c.drawCircle(r - u * 0.5f, y + u * 0.55f, u * 0.22f, p)
        }
    }

    private fun tiles(c: Canvas, t: Float) {
        val s = height / 7.5f; val cx = width / 2f; val cy = height / 2f; val dx = s * 0.866f; val dy = s * 0.5f
        p.style = Paint.Style.FILL
        val step = (t * 14f) % 36f // 27 tiles, then a rest to admire it
        for (i in 0 until 27) {
            val k = (step - i).coerceIn(0f, 1f); if (k <= 0f) continue
            val a = i % 3; val b = i / 3 % 3
            // Three faces around the middle: top, left, right, each a 3×3 of rhombi.
            val (ux, uy, vx, vy) = when (i / 9) { 0 -> floatArrayOf(dx, -dy, -dx, -dy); 1 -> floatArrayOf(-dx, -dy, 0f, s); else -> floatArrayOf(dx, -dy, 0f, s) }
            val ox = cx + ux * a + vx * b; val oy = cy + uy * a + vy * b - (1f - k) * s
            path.reset(); path.moveTo(ox, oy); path.lineTo(ox + ux * 0.92f, oy + uy * 0.92f); path.lineTo(ox + (ux + vx) * 0.92f, oy + (uy + vy) * 0.92f); path.lineTo(ox + vx * 0.92f, oy + vy * 0.92f); path.close()
            p.color = withAlpha(if (i == 13) PINK else if (i < 9) accent else if (i < 18) ink else quiet, (255 * k).toInt())
            c.drawPath(path, p)
        }
    }

    private fun circles(c: Canvas, t: Float) {
        val r = height * 0.34f; val cx = width / 2f; val cy = height / 2f; val side = r * 2
        fun at(d: Float): Pair<Float, Float> { val q = ((d % 4f) + 4f) % 4f; val k = (q % 1f) * side
            return when (q.toInt()) { 0 -> cx - r + k to cy - r; 1 -> cx + r to cy - r + k; 2 -> cx + r - k to cy + r; else -> cx - r to cy + r - k } }
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = height * 0.05f; p.color = quiet
        c.drawRect(cx - r, cy - r, cx + r, cy + r, p)
        val head = t * 1.6f
        p.strokeWidth = height * 0.085f; p.color = PINK
        path.reset(); for (i in 0..24) { val (x, y) = at(head - 1.5f + i * 1.5f / 24); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        c.drawPath(path, p)
        val (x0, y0) = at(head - 0.02f); val (x1, y1) = at(head + 0.02f)
        val a = Math.toDegrees(kotlin.math.atan2(y1 - y0, x1 - x0).toDouble()).toFloat(); val h = height * 0.12f
        p.style = Paint.Style.FILL; c.save(); c.translate(x1, y1); c.rotate(a)
        path.reset(); path.moveTo(h * 1.1f, 0f); path.lineTo(-h * 0.2f, -h); path.lineTo(-h * 0.2f, h); path.close(); c.drawPath(path, p); c.restore()
    }
}

/**
 * Which optional parts of Cubit are switched off, for the server to count: how Tay finds out what people like. No token,
 * name or version goes with it. About once a week, only with global rankings on, and You → Rankings and privacy stops it.
 */
object Habits {
    const val DAYS = 7

    /** The names here are the server's too (feedback.go). */
    fun of(p: Prefs): JSONObject {
        val off = listOf("story" to p.story, "bosses" to p.bosses, "title" to p.funTitle, "loading" to p.funLoading, "news" to p.funNews,
            "moods" to p.funMoods, "badges" to p.funBadges, "seasons" to p.funSeasons).filter { !it.second }.map { it.first }
        val tried = listOf("fun" to p.funSeen, "shapes" to Form.ALL.any { p.formDone(it.key) > 0 }, "boss" to (p.bossSeen > 0)).filter { it.second }.map { it.first }
        return JSONObject().put("off", JSONArray(off)).put("tried", JSONArray(tried)).put("exit", p.exitStyle.name.lowercase(java.util.Locale.ROOT))
    }

    /** The first week only starts the clock: nobody is counted before they've had time to look around and find the switch. */
    fun due(p: Prefs, today: Int): Boolean {
        if (p.habitsDay == 0 || p.habitsDay > today) { p.habitsDay = today; return false }
        return p.postOnline && p.countHabits && today - p.habitsDay >= DAYS
    }

    fun report(p: Prefs, today: Int) {
        if (!due(p, today)) return
        val last = p.habitsDay
        p.habitsDay = today // before the answer, so coming back to the app can't count it twice
        Net.habits(of(p)) { err -> if (err != null) p.habitsDay = last }
    }
}
