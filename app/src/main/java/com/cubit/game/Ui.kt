package com.cubit.game

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import kotlin.math.max
import kotlin.math.min

object Fonts {
    lateinit var display: Typeface   // Barlow Condensed Bold: signage lettering
    lateinit var label: Typeface     // Barlow Condensed SemiBold: labels, buttons
    lateinit var body: Typeface      // Barlow Regular
    lateinit var bodyMedium: Typeface
    /** Text set by the screens is this much smaller in a lettering wider than the house type, so lines still fit. */
    var scale = 1f; private set
    private var house: List<Typeface>? = null

    fun load(ctx: Context) { if (!::display.isInitialized) use(ctx, 0) }

    /** The lettering: 0 the house type (Barlow), 1 the phone's own, 2 typewriter, 3 serif. See Prefs.lettering. */
    fun use(ctx: Context, choice: Int) {
        val faces = when (choice) {
            1 -> Typeface.create("sans-serif-condensed", Typeface.BOLD).let { listOf(it, it, Typeface.SANS_SERIF, Typeface.create("sans-serif-medium", Typeface.NORMAL)) }
            2 -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD).let { listOf(it, it, Typeface.MONOSPACE, it) }
            3 -> Typeface.create(Typeface.SERIF, Typeface.BOLD).let { listOf(it, it, Typeface.SERIF, it) }
            else -> house ?: ctx.assets.let { a -> listOf("BarlowCondensed-Bold", "BarlowCondensed-SemiBold", "Barlow-Regular", "Barlow-Medium").map { Typeface.createFromAsset(a, "fonts/$it.ttf") } }.also { house = it }
        }
        display = faces[0]; label = faces[1]; body = faces[2]; bodyMedium = faces[3]
        scale = when (choice) { 2 -> 0.78f; 3 -> 0.84f; 1 -> 0.94f; else -> 1f }
    }
}

/** How round corners are drawn: every radius is multiplied by [k] (0 sharp, 1 as designed, more is rounder). See Prefs.corners. */
object Shape { var k = 1f }

/** Vibration through the Vibrator service, so effects keep their strength regardless of the system "touch feedback" switch. */
object Haptics {
    var enabled = true
    private var vib: android.os.Vibrator? = null

    fun init(ctx: Context) {
        vib = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator)
    }

    private fun effect(predefined: Int, ms: Long) {
        val v = vib ?: return
        if (!enabled) return
        when {
            Build.VERSION.SDK_INT >= 29 -> v.vibrate(android.os.VibrationEffect.createPredefined(predefined))
            Build.VERSION.SDK_INT >= 26 -> v.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            else -> @Suppress("DEPRECATION") v.vibrate(ms)
        }
    }

    private fun pattern(timings: LongArray, amps: IntArray) {
        val v = vib ?: return
        if (!enabled) return
        if (Build.VERSION.SDK_INT >= 26) v.vibrate(android.os.VibrationEffect.createWaveform(timings, amps, -1))
        else @Suppress("DEPRECATION") v.vibrate(timings, -1)
    }

    /** Buttons, toggles. */
    fun tick() = effect(android.os.VibrationEffect.EFFECT_TICK, 8)
    /** An arrow slides off. */
    fun click() = effect(android.os.VibrationEffect.EFFECT_CLICK, 14)
    /** A powerup fires. */
    fun double() = effect(android.os.VibrationEffect.EFFECT_DOUBLE_CLICK, 24)
    /** An arrow hits a blocker. */
    fun bump() = effect(android.os.VibrationEffect.EFFECT_HEAVY_CLICK, 40)
    fun win() = pattern(longArrayOf(0, 28, 70, 28, 70, 90), intArrayOf(0, 120, 0, 170, 0, 255))
    fun lose() = pattern(longArrayOf(0, 160, 90, 260), intArrayOf(0, 200, 0, 140))
}

/** System "Remove animations" switches animator scale to 0; honour it everywhere we animate by hand. */
fun motionEnabled() = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()

/** One stroke icon family on a 24-unit grid, 2-unit round strokes. */
enum class Glyph { CUBE, ROAM, RANKS, SETTINGS, CLOSE, HINT, RECENTER, ARROW, DICE, REPLAY, SHIELD, FREEZE, LIFE, SCAN, UNDO, FLAME, BADGE, SHARE, BOLT, MORE, PERSON, CHEVRON, CALENDAR, BELL, CHECK, NONE }

class IconView(ctx: Context, var glyph: Glyph, color: Int, private val sizeDp: Int = 24) : View(ctx) {
    var color = color; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path()

    override fun onMeasure(w: Int, h: Int) {
        val s = (sizeDp * resources.displayMetrics.density).toInt()
        setMeasuredDimension(resolveSize(s, w), resolveSize(s, h))
    }

    override fun onDraw(c: Canvas) {
        val s = min(width, height) / 24f
        c.save(); c.translate((width - 24 * s) / 2, (height - 24 * s) / 2); c.scale(s, s)
        p.color = color; p.strokeWidth = 2f; p.style = Paint.Style.STROKE
        path.reset()
        fun poly(vararg xy: Float, close: Boolean = false) {
            path.moveTo(xy[0], xy[1]); var i = 2
            while (i < xy.size) { path.lineTo(xy[i], xy[i + 1]); i += 2 }
            if (close) path.close()
        }
        when (glyph) {
            Glyph.CUBE -> { poly(12f, 3f, 20f, 7.5f, 20f, 16.5f, 12f, 21f, 4f, 16.5f, 4f, 7.5f, close = true); poly(4f, 7.5f, 12f, 12f, 20f, 7.5f); poly(12f, 12f, 12f, 21f) }
            Glyph.ROAM -> { path.addCircle(12f, 12f, 9f, Path.Direction.CW); poly(12f, 6.5f, 14.5f, 12f, 12f, 17.5f, 9.5f, 12f, close = true) }
            Glyph.RANKS -> { poly(3f, 21f, 3f, 14f, 9f, 14f); poly(9f, 21f, 9f, 8f, 15f, 8f, 15f, 21f); poly(15f, 12f, 21f, 12f, 21f, 21f); poly(2f, 21f, 22f, 21f) }
            Glyph.SETTINGS -> { poly(4f, 7f, 20f, 7f); poly(4f, 17f, 20f, 17f); path.addCircle(9f, 7f, 2.6f, Path.Direction.CW); path.addCircle(15f, 17f, 2.6f, Path.Direction.CW) }
            Glyph.CLOSE -> { poly(6f, 6f, 18f, 18f); poly(18f, 6f, 6f, 18f) }
            Glyph.HINT -> { path.addArc(RectF(6f, 3f, 18f, 15f), 140f, 260f); poly(9.2f, 13.6f, 9.6f, 17f, 14.4f, 17f, 14.8f, 13.6f); poly(10f, 20.5f, 14f, 20.5f) }
            Glyph.RECENTER -> { path.addCircle(12f, 12f, 6.5f, Path.Direction.CW); poly(12f, 2f, 12f, 5f); poly(12f, 19f, 12f, 22f); poly(2f, 12f, 5f, 12f); poly(19f, 12f, 22f, 12f) }
            Glyph.ARROW -> { poly(4f, 12f, 19f, 12f); poly(13f, 6f, 19f, 12f, 13f, 18f) }
            Glyph.DICE -> { path.addRoundRect(RectF(4f, 4f, 20f, 20f), 3f, 3f, Path.Direction.CW) }
            Glyph.REPLAY -> { path.addArc(RectF(4.5f, 4.5f, 19.5f, 19.5f), -60f, 300f); poly(16.5f, 2.5f, 17.3f, 6.2f, 13.6f, 7f) }
            Glyph.SHIELD -> { path.moveTo(12f, 3f); path.lineTo(19f, 6f); path.lineTo(19f, 12f); path.cubicTo(19f, 16.5f, 16f, 19.5f, 12f, 21f); path.cubicTo(8f, 19.5f, 5f, 16.5f, 5f, 12f); path.lineTo(5f, 6f); path.close() }
            Glyph.FREEZE -> { path.addCircle(12f, 13.5f, 7.5f, Path.Direction.CW); poly(12f, 13.5f, 12f, 9.5f); poly(10f, 3f, 14f, 3f); poly(12f, 3f, 12f, 6f) }
            Glyph.LIFE -> { path.addCircle(12f, 12f, 8.5f, Path.Direction.CW); poly(12f, 8f, 12f, 16f); poly(8f, 12f, 16f, 12f) }
            Glyph.UNDO -> { poly(9f, 5f, 4f, 10f, 9f, 15f); path.moveTo(4f, 10f); path.lineTo(14f, 10f); path.cubicTo(18f, 10f, 20f, 12.5f, 20f, 15f); path.cubicTo(20f, 17.5f, 18f, 20f, 14f, 20f); path.lineTo(11f, 20f) }
            Glyph.FLAME -> { path.moveTo(12f, 3f); path.cubicTo(14f, 7f, 18f, 9f, 18f, 14f); path.cubicTo(18f, 18f, 15f, 21f, 12f, 21f); path.cubicTo(9f, 21f, 6f, 18f, 6f, 14f); path.cubicTo(6f, 11f, 8f, 9f, 9f, 7f); path.cubicTo(10f, 9f, 11f, 10f, 12f, 10f); path.cubicTo(12f, 8f, 11f, 5f, 12f, 3f); path.close() }
            Glyph.BADGE -> { path.addCircle(12f, 9f, 6f, Path.Direction.CW); poly(8.5f, 13.5f, 7f, 21f, 12f, 18.5f, 17f, 21f, 15.5f, 13.5f) }
            Glyph.SHARE -> { poly(12f, 15f, 12f, 3f); poly(7.5f, 7.5f, 12f, 3f, 16.5f, 7.5f); poly(5f, 12f, 5f, 20f, 19f, 20f, 19f, 12f) }
            Glyph.BOLT -> poly(13f, 2.5f, 5f, 13.5f, 11.5f, 13.5f, 10.5f, 21.5f, 19f, 10f, 12.5f, 10f, close = true)
            Glyph.MORE -> { poly(4f, 7f, 20f, 7f); poly(4f, 12f, 20f, 12f); poly(4f, 17f, 14f, 17f) }
            Glyph.PERSON -> { path.addCircle(12f, 8f, 4f, Path.Direction.CW); path.moveTo(4.5f, 20.5f); path.cubicTo(4.5f, 16f, 8f, 14.5f, 12f, 14.5f); path.cubicTo(16f, 14.5f, 19.5f, 16f, 19.5f, 20.5f) }
            Glyph.CHEVRON -> poly(9f, 5.5f, 15.5f, 12f, 9f, 18.5f)
            Glyph.CHECK -> poly(5f, 12.5f, 10f, 17.5f, 19f, 7f)
            Glyph.NONE -> {} // keeps the icon's place in a list where only some rows carry one
            Glyph.CALENDAR -> { path.addRoundRect(RectF(4f, 5.5f, 20f, 20f), 2f, 2f, Path.Direction.CW); poly(4f, 10f, 20f, 10f); poly(8.5f, 3f, 8.5f, 7f); poly(15.5f, 3f, 15.5f, 7f) }
            Glyph.BELL -> { path.moveTo(6f, 17f); path.lineTo(6f, 11f); path.cubicTo(6f, 7f, 8.5f, 4.5f, 12f, 4.5f); path.cubicTo(15.5f, 4.5f, 18f, 7f, 18f, 11f); path.lineTo(18f, 17f); poly(4f, 17f, 20f, 17f); poly(10.5f, 20.5f, 13.5f, 20.5f) }
            Glyph.SCAN -> { path.moveTo(2.5f, 12f); path.quadTo(12f, 3f, 21.5f, 12f); path.quadTo(12f, 21f, 2.5f, 12f); path.close(); path.addCircle(12f, 12f, 3f, Path.Direction.CW) }
        }
        c.drawPath(path, p)
        if (glyph == Glyph.DICE) {
            p.style = Paint.Style.FILL
            for ((x, y) in listOf(8.5f to 8.5f, 15.5f to 15.5f, 12f to 12f, 15.5f to 8.5f, 8.5f to 15.5f)) c.drawCircle(x, y, 1.4f, p)
        }
        c.restore()
    }
}

/**
 * Split-flap display, the Cubit signature: each cell clatters through characters to its target like a
 * station departure board.
 */
class FlapView(ctx: Context, private val cells: Int, textSp: Float, var tileColor: Int, var inkColor: Int, private val alignRight: Boolean = false) : View(ctx) {
    /** Most flaps a cell runs through to reach its new character; 1 = a clean single flip (clocks). */
    var maxFlips = 4
    var haptics = true
    var sound = true
    var soundVolume = 0.11f
    private val d = resources.displayMetrics
    private val textPx = textSp * d.scaledDensity
    private val cellW = textPx * CELL_RATIO
    private val cellH = textPx * 1.22f
    private val gap = GAP_DP * d.density
    private val cur = CharArray(cells) { ' ' }
    private val target = CharArray(cells) { ' ' }
    private val flipsLeft = IntArray(cells)
    private val flipStart = LongArray(cells)
    private var lastTick = 0L
    private val tile = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.display; textSize = textPx; textAlign = Paint.Align.CENTER }
    private val shade = Paint()
    private val r = RectF()

    var text: String = ""
        set(v) { field = v; setTextInternal(v, motionEnabled()) }

    fun setInstant(v: String) { text = v; setTextInternal(v, false) }

    private fun setTextInternal(v: String, animate: Boolean) {
        val s = v.caps().let { if (it.length > cells) it.take(cells) else if (alignRight) it.padStart(cells) else it.padEnd(cells) }
        val now = SystemClock.uptimeMillis()
        for (i in 0 until cells) {
            target[i] = s[i]
            if (!animate) { cur[i] = s[i]; flipsLeft[i] = 0; continue }
            if (cur[i] == s[i] && flipsLeft[i] == 0) continue
            // The run passes through the characters just before the target, so the last flap always lands on it.
            val ti = idx(s[i]); val dist = ((ti - idx(cur[i])) % ABC.length + ABC.length) % ABC.length
            flipsLeft[i] = min(max(dist, 1), maxFlips)
            flipStart[i] = now + i * 70L
        }
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension((cells * cellW + (cells - 1) * gap).toInt() + 1, cellH.toInt() + 1)

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        var busy = false
        tile.color = tileColor; ink.color = inkColor
        for (i in 0 until cells) {
            val x = i * (cellW + gap)
            r.set(x, 0f, x + cellW, cellH)
            c.drawRoundRect(r, 3 * d.density * Shape.k, 3 * d.density * Shape.k, tile)
            val mid = cellH / 2f
            if (flipsLeft[i] > 0 && now >= flipStart[i]) {
                var p = (now - flipStart[i]) / FLIP.toFloat()
                while (p >= 1f && flipsLeft[i] > 0) {
                    cur[i] = nextFor(i); flipsLeft[i]--; flipStart[i] += FLIP; p -= 1f
                    if (sound) Sfx.flap(soundVolume)
                    if (haptics && now - lastTick > 70) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); lastTick = now }
                }
                if (flipsLeft[i] > 0) {
                    busy = true
                    val next = nextFor(i)
                    // Static halves: new char on top, old char below; the moving flap covers one of them.
                    half(c, x, next, top = true); half(c, x, cur[i], top = false)
                    c.save()
                    if (p < 0.5f) { c.scale(1f, 1f - 2 * p, x, mid); half(c, x, cur[i], top = true, flap = true) }
                    else { c.scale(1f, 2 * p - 1f, x, mid); half(c, x, next, top = false, flap = true) }
                    c.restore()
                } else glyph(c, x, cur[i])
            } else {
                if (flipsLeft[i] > 0) busy = true
                glyph(c, x, cur[i])
            }
            // The hinge line every split-flap tile has.
            shade.color = withAlpha(0xFF000000.toInt(), 110)
            c.drawRect(x, mid - 0.6f * d.density, x + cellW, mid + 0.6f * d.density, shade)
        }
        if (busy) postInvalidateOnAnimation()
    }

    private fun glyph(c: Canvas, x: Float, ch: Char) {
        val base = cellH / 2f - (ink.descent() + ink.ascent()) / 2f
        c.drawText(ch.toString(), x + cellW / 2f, base, ink)
    }

    private fun half(c: Canvas, x: Float, ch: Char, top: Boolean, flap: Boolean = false) {
        c.save()
        val mid = cellH / 2f
        c.clipRect(x, if (top) 0f else mid, x + cellW, if (top) mid else cellH)
        if (flap) { r.set(x, 0f, x + cellW, cellH); c.drawRoundRect(r, 3 * d.density * Shape.k, 3 * d.density * Shape.k, tile) }
        glyph(c, x, ch)
        if (flap) { shade.color = withAlpha(0xFF000000.toInt(), 50); c.drawRect(x, 0f, x + cellW, cellH, shade) }
        c.restore()
    }

    /** Character the current flap reveals: the target on the last flap, otherwise the one leading up to it. */
    private fun nextFor(i: Int): Char {
        if (flipsLeft[i] <= 1) return target[i]
        val n = ABC.length
        return ABC[((idx(target[i]) - flipsLeft[i] + 1) % n + n) % n]
    }

    private fun idx(ch: Char) = ABC.indexOf(ch).let { if (it < 0) 0 else it }

    companion object {
        /** Tile width and gap, shared with the Play screen's fit-to-width calculation. */
        const val CELL_RATIO = 0.64f
        const val GAP_DP = 2.5f
        const val ABC = " ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789:-#×/+%∞"
        const val FLIP = 95L
    }
}

/** Lives as a row of indicator lamps: lit = pink, spent = dark. */
class LampsView(ctx: Context, private val lit: Int, private val off: Int) : View(ctx) {
    var total = 3; set(v) { field = v; requestLayout(); invalidate() }
    var on = 3; set(v) { field = v; invalidate() }
    private val dp = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(((total * 14 + (total - 1) * 6) * dp).toInt() + 1, (14 * dp).toInt())
    override fun onDraw(c: Canvas) {
        for (i in 0 until total) {
            val x = i * 20 * dp
            r.set(x, 0f, x + 14 * dp, 14 * dp)
            p.color = if (i < on) lit else off
            c.drawRoundRect(r, 3 * dp, 3 * dp, p)
            if (i < on) { p.color = withAlpha(0xFFFFFFFF.toInt(), 90); r.set(x + 3 * dp, 3 * dp, x + 7 * dp, 6 * dp); c.drawRoundRect(r, dp, dp, p) }
        }
    }
}

/** The levels on the way to the next cube size, left to right: a dot each. [done] of them are won, the next is ringed. */
class LegView(ctx: Context, private val done: Int, private val count: Int, private val on: Int, private val off: Int,
              private val here: Int, private val bg: Int) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(((count * 22 + 8) * dp).toInt(), (16 * dp).toInt())
    override fun onDraw(c: Canvas) {
        val y = height / 2f
        fun x(i: Int) = (7 + i * 22) * dp
        p.style = Paint.Style.STROKE; p.strokeWidth = 2 * dp
        // The line runs on past the last level, toward what's next.
        for (i in 0 until count) { p.color = if (i < done) on else off; c.drawLine(x(i), y, if (i == count - 1) width.toFloat() else x(i + 1), y, p) }
        for (i in 0 until count) {
            p.style = Paint.Style.FILL
            when {
                i < done -> { p.color = on; c.drawCircle(x(i), y, 4 * dp, p) }
                i == done -> { p.color = bg; c.drawCircle(x(i), y, 6 * dp, p); p.style = Paint.Style.STROKE; p.color = here; c.drawCircle(x(i), y, 4.5f * dp, p) }
                else -> { p.color = off; c.drawCircle(x(i), y, 3 * dp, p) }
            }
        }
    }
}

/** A campaign level on the Levels page: its number over three pips, as many lit as its medal is worth. */
class LevelCell(ctx: Context, private val level: Int, private val medal: Int, private val ink: Int, private val tile: Int, private val line: Int) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (56 * dp).toInt())
    override fun onDraw(c: Canvas) {
        r.set(2 * dp, 2 * dp, width - 2 * dp, height - 2 * dp)
        val rad = 6 * dp * Shape.k
        p.style = Paint.Style.FILL; p.color = tile; c.drawRoundRect(r, rad, rad, p)
        if (medal == Medals.GOLD) { p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * dp; p.color = COLORS[2]; c.drawRoundRect(r, rad, rad, p); p.style = Paint.Style.FILL }
        p.color = ink; p.typeface = Fonts.label; p.textAlign = Paint.Align.CENTER
        p.textSize = (if (level > 999) 15 else 18) * dp * resources.configuration.fontScale.coerceAtMost(1.15f)
        c.drawText("$level", width / 2f, 27 * dp, p)
        for (i in 0 until 3) {
            p.color = if (i < medal) COLORS[medal - 1] else line
            c.drawCircle(width / 2f + (i - 1) * 10 * dp, 40 * dp, 3 * dp, p)
        }
    }

    companion object {
        /** Bronze, silver, gold. The pips say the same by their number, so nothing hangs on telling the colours apart. */
        val COLORS = intArrayOf(android.graphics.Color.rgb(205, 138, 92), android.graphics.Color.rgb(196, 204, 216), android.graphics.Color.rgb(240, 190, 62))
    }
}

/** A cube face that grows with the cube: [scale] 0 for the smallest size, 1 for the full one. Filled once reached. */
class SizeMark(ctx: Context, private val scale: Float, private val reached: Boolean, private val current: Boolean,
               private val on: Int, private val off: Int) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun onDraw(c: Canvas) {
        val half = (7 + 9 * scale) * dp
        r.set(width / 2f - half, height / 2f - half, width / 2f + half, height / 2f + half)
        if (reached && !current) { p.style = Paint.Style.FILL; p.color = on; c.drawRoundRect(r, 3 * dp, 3 * dp, p) }
        else { p.style = Paint.Style.STROKE; p.strokeWidth = (if (current) 3f else 2f) * dp; p.color = if (current) on else off; c.drawRoundRect(r, 3 * dp, 3 * dp, p) }
    }
}

/** Lays children out left to right and wraps to a new line when one doesn't fit, like words in a paragraph. */
class FlowLayout(ctx: Context, private val hGap: Int, private val vGap: Int) : android.view.ViewGroup(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        var x = 0; var y = 0; var lineH = 0; var widest = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + c.measuredWidth > maxW) { x = 0; y += lineH + vGap; lineH = 0 }
            x += c.measuredWidth + hGap; lineH = maxOf(lineH, c.measuredHeight); widest = maxOf(widest, x - hGap)
        }
        // Wrap-content: only as wide as the widest line, so a parent can centre it.
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(widthMeasureSpec) else widest + paddingLeft + paddingRight
        setMeasuredDimension(w, y + lineH + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l - paddingLeft - paddingRight
        var x = 0; var y = 0; var lineH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            if (x > 0 && x + c.measuredWidth > maxW) { x = 0; y += lineH + vGap; lineH = 0 }
            c.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + c.measuredWidth, paddingTop + y + c.measuredHeight)
            x += c.measuredWidth + hGap; lineH = maxOf(lineH, c.measuredHeight)
        }
    }
}

/** A colour picked by hand: how light and how strong on the square, the hue on the bar under it. */
class ColorPicker(ctx: Context, start: Int, private val line: Int, private val onPick: (Int) -> Unit) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(start, it) }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val barH = 36 * dp
    private val gap = 14 * dp
    private var onBar = false
    private var shadeFor = -1f
    private var tint: android.graphics.Shader? = null
    private var dark: android.graphics.Shader? = null
    private var rainbow: android.graphics.Shader? = null
    private val squareH get() = height - gap - barH

    var color: Int
        get() = android.graphics.Color.HSVToColor(hsv)
        set(v) { android.graphics.Color.colorToHSV(v, hsv); invalidate() }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (min(width * 0.55f, 200 * dp) + gap + barH).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { shadeFor = -1f; rainbow = null }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val sq = squareH; val rad = 6 * dp * Shape.k
        val clamp = android.graphics.Shader.TileMode.CLAMP
        if (shadeFor != hsv[0]) {
            shadeFor = hsv[0]
            tint = android.graphics.LinearGradient(0f, 0f, w, 0f, -1, android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f)), clamp)
            dark = android.graphics.LinearGradient(0f, 0f, 0f, sq, 0, 0xFF000000.toInt(), clamp)
        }
        if (rainbow == null) rainbow = android.graphics.LinearGradient(0f, 0f, w, 0f, IntArray(7) { android.graphics.Color.HSVToColor(floatArrayOf(it * 60f % 360f, 1f, 1f)) }, null, clamp)
        p.style = Paint.Style.FILL
        r.set(0f, 0f, w, sq)
        p.shader = tint; c.drawRoundRect(r, rad, rad, p)
        p.shader = dark; c.drawRoundRect(r, rad, rad, p)
        r.set(0f, sq + gap, w, sq + gap + barH)
        p.shader = rainbow; c.drawRoundRect(r, rad, rad, p)
        p.shader = null
        knob(c, hsv[1] * w, (1 - hsv[2]) * sq, color)
        knob(c, hsv[0] / 360f * w, sq + gap + barH / 2, android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f)))
    }

    private fun knob(c: Canvas, x: Float, y: Float, fill: Int) {
        val cx = x.coerceIn(11 * dp, width - 11 * dp); val cy = if (y > squareH) y else y.coerceIn(11 * dp, squareH - 11 * dp)
        p.style = Paint.Style.FILL; p.color = 0x66000000; c.drawCircle(cx, cy + dp, 12 * dp, p)
        p.color = -1; c.drawCircle(cx, cy, 11 * dp, p)
        p.color = fill; c.drawCircle(cx, cy, 8 * dp, p)
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { onBar = e.y > squareH + gap / 2; parent?.requestDisallowInterceptTouchEvent(true) }
            android.view.MotionEvent.ACTION_MOVE -> {}
            else -> return true
        }
        val x = (e.x / width).coerceIn(0f, 1f)
        if (onBar) hsv[0] = x * 359.9f else { hsv[1] = x; hsv[2] = 1 - (e.y / squareH).coerceIn(0f, 1f) }
        invalidate(); onPick(color)
        return true
    }
}

/** A look at a glance: the ground, a cube with arrows on it, a heading, a button and a panel, in its own colours. */
class LookPreview(ctx: Context, colors: IntArray, private val heading: String, private val button: String, private val note: String) : View(ctx) {
    var colors = colors; set(v) { field = v; invalidate() }
    private val dp = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val path = Path()

    private fun arrow(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, color: Int) {
        p.style = Paint.Style.STROKE; p.strokeWidth = 2.6f * dp; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND; p.color = color
        val dx = x1 - x0; val dy = y1 - y0; val len = kotlin.math.hypot(dx, dy); val ux = dx / len; val uy = dy / len; val h = 5 * dp
        path.rewind(); path.moveTo(x0, y0); path.lineTo(x1, y1)
        path.moveTo(x1 - ux * h - uy * h, y1 - uy * h + ux * h); path.lineTo(x1, y1); path.lineTo(x1 - ux * h + uy * h, y1 - uy * h - ux * h)
        c.drawPath(path, p); p.style = Paint.Style.FILL
    }

    override fun onDraw(c: Canvas) {
        val s = Looks.shown(colors); val w = width.toFloat(); val h = height.toFloat(); val rad = 6 * dp * Shape.k; val pad = 14 * dp
        val text = s[Looks.TEXT]; val bg = s[Looks.BG]
        p.style = Paint.Style.FILL; p.color = bg; r.set(0f, 0f, w, h); c.drawRoundRect(r, rad, rad, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp; p.color = mix(text, bg, 0.82f); r.inset(dp / 2, dp / 2); c.drawRoundRect(r, rad, rad, p)
        // The cube: one face, three arrows and the pink one.
        val side = h - 2 * pad
        p.style = Paint.Style.FILL; p.color = s[Looks.FACE]; r.set(pad, pad, pad + side, pad + side); c.drawRoundRect(r, rad * 0.5f, rad * 0.5f, p)
        val u = side / 5
        arrow(c, pad + u, pad + u * 4, pad + u, pad + u * 1.2f, s[Looks.INK])
        arrow(c, pad + u * 2, pad + u, pad + u * 4, pad + u, s[Looks.INK])
        arrow(c, pad + u * 4, pad + u * 4, pad + u * 4, pad + u * 2.2f, s[Looks.INK])
        arrow(c, pad + u * 3.2f, pad + u * 3, pad + u * 2, pad + u * 3, PINK)
        // Beside it: a heading, a line of quiet text, then a button and a panel.
        val x = pad * 2 + side
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.LEFT
        p.typeface = Fonts.display; p.textSize = 22 * dp * Fonts.scale; p.color = text
        c.drawText(heading.caps(), x, pad + 18 * dp, p)
        p.typeface = Fonts.body; p.textSize = 13 * dp * Fonts.scale; p.color = mix(text, bg, 0.38f)
        c.drawText(note, x, pad + 37 * dp, p)
        val top = h - pad - 34 * dp; val half = (w - pad - x - 8 * dp) / 2
        p.color = s[Looks.ACCENT]; r.set(x, top, x + half, top + 34 * dp); c.drawRoundRect(r, rad, rad, p)
        p.typeface = Fonts.label; p.textSize = 15 * dp * Fonts.scale; p.textAlign = Paint.Align.CENTER
        p.color = if (Looks.luminance(s[Looks.ACCENT]) > 0.45) 0xFF0E1B3D.toInt() else -1
        c.drawText(button.caps(), x + half / 2, top + 22 * dp, p)
        p.color = s[Looks.PANEL]; r.set(x + half + 8 * dp, top, w - pad, top + 34 * dp); c.drawRoundRect(r, rad, rad, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp; p.color = mix(text, bg, 0.82f); c.drawRoundRect(r, rad, rad, p)
        p.style = Paint.Style.FILL; p.color = text; c.drawText("Aa", x + half + 8 * dp + half / 2, top + 22 * dp, p)
        p.textAlign = Paint.Align.LEFT
    }
}
