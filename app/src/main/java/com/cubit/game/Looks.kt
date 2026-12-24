package com.cubit.game

import kotlin.math.pow

/**
 * A look the player built themselves: six colours (ground, cube, arrows, accent, text, panels), how round the
 * corners are and the lettering. It travels as a short code, so a look can be passed on: cubit://look/<code>.
 */
class Look(val colors: IntArray, val corners: Int = 1, val font: Int = 0)

object Looks {
    const val BG = 0; const val FACE = 1; const val INK = 2; const val ACCENT = 3; const val TEXT = 4; const val PANEL = 5
    const val SLOTS = 6
    /** What the code calls the look as a colourway; a screen shows it translated. */
    const val NAME = "My look"
    /** Corner radii are multiplied by one of these: sharp, standard, round. */
    val CORNERS = floatArrayOf(0f, 1f, 2.4f)
    /** Lettering: the house type, the phone's own, typewriter, serif. */
    const val FONTS = 4

    /** As text: "1" (the format), six colours as hex, then the corners and the lettering. 39 characters. */
    fun encode(l: Look) = "1" + l.colors.joinToString("") { "%06x".format(it and 0xFFFFFF) } + l.corners + l.font

    /** A code, or a whole link or message with one in it. Null unless every part of it makes sense. */
    fun decode(s: String): Look? {
        val code = Regex("(?<![0-9a-fA-F])1[0-9a-fA-F]{36}[0-9]{2}(?![0-9a-fA-F])").find(s)?.value ?: return null
        val colors = IntArray(SLOTS) { code.substring(1 + it * 6, 7 + it * 6).toInt(16) or OPAQUE }
        val corners = code[37] - '0'; val font = code[38] - '0'
        if (corners !in CORNERS.indices || font !in 0 until FONTS) return null
        return Look(colors, corners, font)
    }

    /** "#0E1B3D", and back: three or six hex digits, with or without the "#". */
    fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
    fun parseHex(s: String): Int? {
        val h = s.trim().removePrefix("#")
        val six = when {
            h.length == 6 -> h
            h.length == 3 -> h.map { "$it$it" }.joinToString("")
            else -> return null
        }
        return six.toIntOrNull(16)?.let { it or OPAQUE }
    }

    /** How bright a colour is, 0 to 1, and how far two stand apart, 1 to 21 (the WCAG measures). */
    fun luminance(c: Int): Double {
        fun ch(v: Int) = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(c shr 16 and 255) + 0.7152 * ch(c shr 8 and 255) + 0.0722 * ch(c and 255)
    }
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a); val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun blend(a: Int, b: Int, k: Double): Int {
        fun ch(shift: Int) = ((a shr shift and 255) * (1 - k) + (b shr shift and 255) * k).toInt().coerceIn(0, 255)
        return OPAQUE or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** [fg], moved towards white or black (whichever can get there) just far enough to stand [min] apart from [bg]. */
    fun legible(fg: Int, bg: Int, min: Double): Int {
        if (contrast(fg, bg) >= min) return fg
        val pole = if (contrast(WHITE, bg) >= contrast(BLACK, bg)) WHITE else BLACK
        for (step in 1..20) blend(fg, pole, step / 20.0).let { if (contrast(it, bg) >= min) return it }
        return pole
    }

    /**
     * The colours as they are shown. A look can't make the game unreadable: text stands out from the ground and the
     * panels, the arrows from the cube, the accent and the cube from the ground. Anything that doesn't is nudged.
     */
    fun shown(picked: IntArray): IntArray {
        val c = picked.copyOf()
        c[TEXT] = legible(c[TEXT], c[BG], 4.5)
        // Panels carry the same text: one that fights it moves towards the ground, where the text is known to work.
        for (step in 1..10) { if (contrast(c[TEXT], c[PANEL]) >= 4.0) break; c[PANEL] = blend(picked[PANEL], c[BG], step / 10.0) }
        // These floors sit just under the least any of Cubit's own colourways has, so copying one changes nothing.
        c[ACCENT] = legible(c[ACCENT], c[BG], 2.5)
        c[FACE] = legible(c[FACE], c[BG], 1.12)
        c[INK] = legible(c[INK], c[FACE], 2.3)
        return c
    }

    fun of(t: Theme) = intArrayOf(t.bg, t.face, t.ink, t.accent, t.text, t.panel)
    fun theme(picked: IntArray) = shown(picked).let { Theme(NAME, it[BG], it[FACE], it[INK], it[ACCENT], it[TEXT], it[PANEL]) }

    private const val OPAQUE = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = OPAQUE
}
