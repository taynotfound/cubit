package com.cubit.game

import java.io.OutputStream

/**
 * A small animated-GIF writer, for sharing a solve as a clip. Plain Kotlin and nothing else, so the F-Droid build
 * stays free of extra libraries and the encoder can be tested without a phone.
 *
 * One palette for the whole clip ([palette], median cut over a few sample frames), and from the second frame on only
 * the pixels that changed are written: the rest are "transparent" and show the frame before.
 */
class Gif(private val out: OutputStream, private val w: Int, private val h: Int, private val palette: IntArray, private val delayMs: Int) {
    /** 5 bits a channel → palette index, filled in as colours turn up. */
    private val nearest = ByteArray(32768)
    private val known = BooleanArray(32768)
    private var last: ByteArray? = null
    private val transparent = 255

    init {
        require(palette.size <= 255) { "255 colours at most: index 255 is the see-through one" }
        out.write("GIF89a".toByteArray())
        short(w); short(h)
        out.write(0xF7); out.write(0); out.write(0) // a global table of 256 colours
        for (i in 0 until 256) { val c = palette.getOrElse(i) { 0 }; out.write(c shr 16 and 255); out.write(c shr 8 and 255); out.write(c and 255) }
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 11)); out.write("NETSCAPE2.0".toByteArray()); out.write(byteArrayOf(3, 1, 0, 0, 0)) // loop forever
    }

    private fun short(v: Int) { out.write(v and 255); out.write(v shr 8 and 255) }

    private fun index(rgb: Int): Byte {
        val key = (rgb shr 19 and 31 shl 10) or (rgb shr 11 and 31 shl 5) or (rgb shr 3 and 31)
        if (!known[key]) {
            val r = rgb shr 16 and 255; val g = rgb shr 8 and 255; val b = rgb and 255
            var best = 0; var bestD = Int.MAX_VALUE
            for (i in palette.indices) {
                val p = palette[i]; val dr = r - (p shr 16 and 255); val dg = g - (p shr 8 and 255); val db = b - (p and 255)
                val d = dr * dr * 2 + dg * dg * 4 + db * db * 3
                if (d < bestD) { bestD = d; best = i }
            }
            nearest[key] = best.toByte(); known[key] = true
        }
        return nearest[key]
    }

    /** Adds a frame of [w]×[h] pixels (0xRRGGBB; any alpha is ignored). [holdMs] keeps it on screen longer than the rest. */
    fun frame(pixels: IntArray, holdMs: Int = delayMs) {
        val idx = ByteArray(w * h) { index(pixels[it]) }
        val prev = last
        // The box around what changed: only that is written.
        var x0 = 0; var y0 = 0; var x1 = w - 1; var y1 = h - 1
        if (prev != null) {
            x0 = w; y0 = h; x1 = -1; y1 = -1
            for (y in 0 until h) for (x in 0 until w) if (idx[y * w + x] != prev[y * w + x]) {
                if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
            }
            if (x1 < 0) { x0 = 0; y0 = 0; x1 = 0; y1 = 0 } // nothing moved: one see-through pixel keeps the timing
        }
        val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
        val data = ByteArray(bw * bh)
        for (y in 0 until bh) for (x in 0 until bw) {
            val i = (y0 + y) * w + x0 + x
            data[y * bw + x] = if (prev != null && prev[i] == idx[i]) transparent.toByte() else idx[i]
        }
        // Graphic control: leave the frame in place, delay in hundredths, and which index is see-through.
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, if (prev != null) 0x05 else 0x04)); short((holdMs / 10).coerceAtLeast(2)); out.write(transparent); out.write(0)
        out.write(0x2C); short(x0); short(y0); short(bw); short(bh); out.write(0)
        lzw(data)
        last = idx
    }

    fun finish() { out.write(0x3B); out.flush() }

    /** GIF's LZW with 8-bit symbols, in sub-blocks of up to 255 bytes. */
    private fun lzw(data: ByteArray) {
        out.write(8)
        val block = ByteArray(255); var blockN = 0
        var acc = 0; var bits = 0
        fun emit(code: Int, size: Int) {
            acc = acc or (code shl bits); bits += size
            while (bits >= 8) {
                block[blockN++] = acc.toByte(); acc = acc ushr 8; bits -= 8
                if (blockN == 255) { out.write(255); out.write(block, 0, 255); blockN = 0 }
            }
        }
        val clear = 256; val end = 257
        // The dictionary: (prefix code, next byte) → code, as an open-addressed hash table.
        val size = 5003
        val keys = IntArray(size); val vals = IntArray(size)
        var next = 258; var codeSize = 9
        fun reset() { java.util.Arrays.fill(keys, -1); next = 258; codeSize = 9 }
        reset(); emit(clear, codeSize)
        var cur = data[0].toInt() and 255
        for (i in 1 until data.size) {
            val c = data[i].toInt() and 255
            val key = (cur shl 8) or c
            var slot = (key * 31 + c) % size; if (slot < 0) slot += size
            var found = -1
            while (keys[slot] != -1) { if (keys[slot] == key) { found = vals[slot]; break }; slot++; if (slot == size) slot = 0 }
            if (found >= 0) { cur = found; continue }
            emit(cur, codeSize)
            if (next < 4096) {
                keys[slot] = key; vals[slot] = next
                if (next == 1 shl codeSize) codeSize++
                next++
            } else { emit(clear, codeSize); reset() }
            cur = c
        }
        emit(cur, codeSize); emit(end, codeSize)
        if (bits > 0) { block[blockN++] = acc.toByte(); if (blockN == 255) { out.write(255); out.write(block, 0, 255); blockN = 0 } }
        if (blockN > 0) { out.write(blockN); out.write(block, 0, blockN) }
        out.write(0)
    }

    companion object {
        /**
         * Up to [max] colours that cover [samples] (frames of 0xRRGGBB pixels) well: median cut over a histogram of
         * 5 bits a channel. The boxes with the most pixels are split first, along their longest side, at the median.
         */
        fun palette(samples: List<IntArray>, max: Int = 255): IntArray {
            val hist = IntArray(32768)
            for (s in samples) for (p in s) hist[(p shr 19 and 31 shl 10) or (p shr 11 and 31 shl 5) or (p shr 3 and 31)]++
            class Box(val cols: IntArray) {
                val count = cols.sumOf { hist[it].toLong() }
                fun range(shift: Int) = cols.maxOf { it shr shift and 31 } - cols.minOf { it shr shift and 31 }
                val longest = intArrayOf(10, 5, 0).maxBy { range(it) }
                val splittable get() = cols.size > 1
            }
            val used = (0 until 32768).filter { hist[it] > 0 }.toIntArray()
            if (used.isEmpty()) return intArrayOf(0)
            val boxes = arrayListOf(Box(used))
            while (boxes.size < max) {
                // Pixel count times spread: a big flat area needs no more colours, a wide box with few pixels does.
                val b = boxes.filter { it.splittable }.maxByOrNull { it.count * (1 + it.range(it.longest)) } ?: break
                val sorted = b.cols.sortedBy { it shr b.longest and 31 }
                var run = 0L; var cut = 1
                for (i in sorted.indices) { run += hist[sorted[i]]; if (run * 2 >= b.count) { cut = (i + 1).coerceIn(1, sorted.size - 1); break } }
                boxes.remove(b)
                boxes.add(Box(sorted.subList(0, cut).toIntArray())); boxes.add(Box(sorted.subList(cut, sorted.size).toIntArray()))
            }
            return IntArray(boxes.size) { i ->
                val b = boxes[i]; var r = 0L; var g = 0L; var bl = 0L
                for (c in b.cols) { val n = hist[c]; r += (c shr 10 and 31) * 8L * n + 4L * n; g += (c shr 5 and 31) * 8L * n + 4L * n; bl += (c and 31) * 8L * n + 4L * n }
                ((r / b.count).toInt() shl 16) or ((g / b.count).toInt() shl 8) or (bl / b.count).toInt()
            }
        }
    }
}

/** How a solve of [taps] taps is paced as a clip: every tap gets the same beat, and the whole thing stays short. */
object ClipPlan {
    const val FRAME_MS = 80
    /** The cube sits still for a moment first, and turns a little longer once it's solved. */
    const val LEAD_FRAMES = 6
    const val TAIL_FRAMES = 22
    /** About ten seconds of taps at most: long solves play faster, short ones never slower than two taps a second. */
    fun framesPerTap(taps: Int): Double = (125.0 / taps.coerceAtLeast(1)).coerceIn(0.5, 6.0)
    fun frames(taps: Int) = LEAD_FRAMES + Math.ceil(taps * framesPerTap(taps)).toInt() + TAIL_FRAMES
    /** How many taps have been played once frame [f] is drawn. */
    fun tapsBy(f: Int, taps: Int) = (((f - LEAD_FRAMES + 1) / framesPerTap(taps)).toInt()).coerceIn(0, taps)
}
