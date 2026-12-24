package com.cubit.game

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class GifTest {
    /** A plain GIF reader, written from the format rather than from the writer: what it reads back must be what went in. */
    private class Read(val b: ByteArray) {
        var at = 0
        fun u8() = b[at++].toInt() and 255
        fun u16() = u8() or (u8() shl 8)
        val w: Int; val h: Int; val table = IntArray(256)
        val frames = ArrayList<IntArray>(); val delays = ArrayList<Int>(); var loops = false
        init {
            assertEquals("GIF89a", String(b, 0, 6)); at = 6
            w = u16(); h = u16(); assertEquals(0xF7, u8()); at += 2
            for (i in 0 until 256) table[i] = (u8() shl 16) or (u8() shl 8) or u8()
            val canvas = IntArray(w * h); var transparent = -1; var delay = 0
            while (true) when (val kind = u8()) {
                0x3B -> break
                0x21 -> when (u8()) {
                    0xF9 -> { assertEquals(4, u8()); val flags = u8(); delay = u16() * 10; val t = u8(); transparent = if (flags and 1 == 1) t else -1; assertEquals(0, u8()) }
                    0xFF -> { loops = true; var n = u8(); while (n > 0) { at += n; n = u8() } }
                    else -> throw AssertionError("unknown extension")
                }
                0x2C -> {
                    val x0 = u16(); val y0 = u16(); val bw = u16(); val bh = u16(); assertEquals(0, u8())
                    val px = unLzw(bw * bh)
                    for (y in 0 until bh) for (x in 0 until bw) { val i = px[y * bw + x]; if (i != transparent) canvas[(y0 + y) * w + x0 + x] = table[i] }
                    frames.add(canvas.copyOf()); delays.add(delay)
                }
                else -> throw AssertionError("unknown block $kind at $at")
            }
        }
        private fun unLzw(n: Int): IntArray {
            val min = u8(); val clear = 1 shl min; val end = clear + 1
            val data = ByteArrayOutputStream(); var len = u8(); while (len > 0) { data.write(b, at, len); at += len; len = u8() }
            val d = data.toByteArray(); var bit = 0
            fun code(size: Int): Int { var v = 0; for (i in 0 until size) { if (d[bit shr 3].toInt() shr (bit and 7) and 1 == 1) v = v or (1 shl i); bit++ }; return v }
            val out = IntArray(n); var o = 0
            val prefix = IntArray(4096); val suffix = IntArray(4096); val stack = IntArray(4097)
            var size = min + 1; var next = end + 1; var old = -1
            while (true) {
                val c = code(size)
                if (c == clear) { size = min + 1; next = end + 1; old = -1; continue }
                if (c == end) break
                var sp = 0; var cur = c
                if (old >= 0 && c >= next) { var f = old; while (f >= clear) f = prefix[f]; stack[sp++] = f; cur = old }
                while (cur >= clear) { stack[sp++] = suffix[cur]; cur = prefix[cur] }
                stack[sp++] = cur
                if (old >= 0 && next < 4096) { prefix[next] = old; suffix[next] = cur; next++; if (next == 1 shl size && size < 12) size++ }
                while (sp > 0) out[o++] = stack[--sp]
                old = c
            }
            assertEquals(n, o)
            return out
        }
    }

    @Test fun whatGoesInComesBackOut() {
        val w = 37; val h = 23
        val colours = intArrayOf(0x102040, 0xFFFFFF, 0xFFC830, 0xFF4F9A, 0x2040C0)
        val r = Rng(7)
        // Noisy frames stress the dictionary (it fills and resets); the flat ones are what a cube looks like.
        val frames = List(5) { f -> IntArray(w * h) { i -> if (f % 2 == 0) colours[r.nextInt(colours.size)] else colours[(i / w / 6 + f) % colours.size] } }
        val out = ByteArrayOutputStream()
        val gif = Gif(out, w, h, colours, 80)
        frames.forEachIndexed { i, f -> gif.frame(f, if (i == 4) 1500 else 80) }
        gif.finish()
        val back = Read(out.toByteArray())
        assertEquals(w, back.w); assertEquals(h, back.h); assertTrue(back.loops)
        assertEquals(5, back.frames.size)
        frames.forEachIndexed { i, f -> assertArrayEquals("frame $i", f, back.frames[i]) }
        assertEquals(listOf(80, 80, 80, 80, 1500), back.delays)
    }

    @Test fun aBigNoisyFrameSurvivesTheDictionaryFillingUp() {
        val w = 200; val h = 120; val r = Rng(3)
        val colours = IntArray(200) { (r.nextInt(256) shl 16) or (r.nextInt(256) shl 8) or r.nextInt(256) }
        val a = IntArray(w * h) { colours[r.nextInt(200)] }
        val b = a.copyOf().also { for (i in 5000 until 5200) it[i] = colours[(i * 7) % 200] }
        val out = ByteArrayOutputStream()
        Gif(out, w, h, colours, 80).apply { frame(a); frame(b); frame(b); finish() }
        val back = Read(out.toByteArray())
        assertArrayEquals(a, back.frames[0]); assertArrayEquals(b, back.frames[1]); assertArrayEquals(b, back.frames[2])
        // Unchanged pixels aren't written again: the second and third frames are tiny next to the first.
        assertTrue(out.size() < w * h * 2)
    }

    @Test fun thePaletteKeepsAFewPinkPixelsAmongALotOfBlue() {
        val px = IntArray(10_000) { if (it < 9_900) 0x1C3A8E + (it % 7) * 0x010101 else if (it < 9_960) 0xFF4F9A else 0xFFFFFF }
        val pal = Gif.palette(listOf(px), 16)
        assertTrue(pal.size <= 16)
        fun has(c: Int) = pal.any { p -> Math.abs((p shr 16 and 255) - (c shr 16 and 255)) < 12 && Math.abs((p shr 8 and 255) - (c shr 8 and 255)) < 12 && Math.abs((p and 255) - (c and 255)) < 12 }
        assertTrue("pink", has(0xFF4F9A)); assertTrue("white", has(0xFFFFFF)); assertTrue("blue", has(0x1C3A8E))
    }

    @Test fun aClipStaysShortHoweverLongTheSolve() {
        for (taps in listOf(1, 5, 12, 40, 146, 400)) {
            val frames = ClipPlan.frames(taps)
            assertTrue("$taps taps: $frames frames", frames in 30..260)
            assertEquals(0, ClipPlan.tapsBy(0, taps))
            assertEquals("every tap is played before the tail", taps, ClipPlan.tapsBy(frames - ClipPlan.TAIL_FRAMES, taps))
            assertTrue((1 until frames).all { ClipPlan.tapsBy(it, taps) >= ClipPlan.tapsBy(it - 1, taps) })
        }
        assertTrue("a long solve is about ten seconds of taps", ClipPlan.frames(146) * ClipPlan.FRAME_MS < 13_000)
    }
}
