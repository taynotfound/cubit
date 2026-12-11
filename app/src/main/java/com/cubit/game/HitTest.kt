package com.cubit.game

import kotlin.math.abs
import kotlin.math.hypot

/** One possible tap target: the screen position of one cell of [target] on [face]. */
internal data class HitCandidate(val target: Int, val face: Int, val x: Float, val y: Float)

/** How square a face is to the camera: 1 head-on, 0 at the silhouette. */
internal fun faceWeight(facing: Float, camDist: Float): Float =
    (facing / (camDist - 1f)).coerceIn(0f, 1f)

/** Faces below this weight are edge-on slivers. Their cells are squeezed together, so they are easy to
 *  catch by accident when the player is aiming at the face behind them. */
private const val SLIVER = 0.35f
/** Extra cost, in cell widths, for a face with no visible area. */
private const val SLIVER_COST = 0.6f
/** Extra cost, in cell widths, for an arrow on a face other than the one under the finger. */
private const val OTHER_FACE_COST = 0.5f
/** A tap is accepted within this many cell widths of a cell centre. */
internal const val REACH_CELLS = 0.9f

/** Screen-space cost of a tap [distance] px from a cell centre. A sliver face costs extra, growing as it
 *  turns away, without ever becoming impossible to tap deliberately. */
internal fun hitCost(distance: Float, cellPx: Float, weight: Float): Float {
    val sliver = ((SLIVER - weight) / SLIVER).coerceIn(0f, 1f)
    return distance + cellPx * SLIVER_COST * sliver * sliver
}

/**
 * The face whose outline on screen holds ([x], [y]), or -1 when the tap is off the cube.
 *
 * [outlines] is indexed by face: the face's four corners as projected, in order around it
 * (x0, y0, x1, y1, x2, y2, x3, y3), or null for a face the camera can't see. The faces in view never
 * overlap, so at most one holds the point.
 */
internal fun faceUnder(x: Float, y: Float, outlines: Array<FloatArray?>): Int {
    for (f in outlines.indices) {
        val o = outlines[f] ?: continue
        var pos = false; var neg = false
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val cross = (o[2 * j] - o[2 * i]) * (y - o[2 * i + 1]) - (o[2 * j + 1] - o[2 * i + 1]) * (x - o[2 * i])
            if (cross > 0f) pos = true else if (cross < 0f) neg = true
        }
        if (!(pos && neg)) return f
    }
    return -1
}

/** How wide a face's outline is at its narrowest, in pixels: how thick an edge-on face looks on screen. */
internal fun narrowestWidth(o: FloatArray): Float {
    var best = Float.MAX_VALUE
    for (i in 0 until 4) {
        val j = (i + 1) % 4
        val ex = o[2 * j] - o[2 * i]; val ey = o[2 * j + 1] - o[2 * i + 1]
        val len = hypot(ex, ey)
        if (len == 0f) continue
        var far = 0f
        for (k in 0 until 4) far = maxOf(far, abs(ex * (o[2 * k + 1] - o[2 * i + 1]) - ey * (o[2 * k] - o[2 * i])) / len)
        best = minOf(best, far)
    }
    return if (best == Float.MAX_VALUE) 0f else best
}

/**
 * Which faces a tap may pick an arrow from. A face turned towards the camera always may. A sliver may
 * only when the tap lands on it ([under]) and it is at least [minSliverPx] across on screen: thinner
 * than that, nobody can aim at it, so a tap near it was meant for the face beside it.
 */
internal fun tappableFaces(under: Int, weights: FloatArray, outlines: Array<FloatArray?>, minSliverPx: Float): BooleanArray =
    BooleanArray(weights.size) { f ->
        val o = outlines.getOrNull(f)
        when {
            o == null -> false
            weights[f] >= SLIVER -> true
            else -> f == under && narrowestWidth(o) >= minSliverPx
        }
    }

/**
 * The target nearest to ([x], [y]) that is worth a tap, or -1.
 *
 * [cellPx] is one cell's on-screen width and [slopPx] the finger-sized margin, in pixels. [weights] is
 * indexed by face. Every visible cell is a candidate, so an imprecise tap can land in the gap between
 * cells and still find the arrow it was meant for. The sliver cost only chooses between targets that
 * are already inside the raw finger reach, so a deliberate tap on a sliver still works.
 *
 * [under] is the face under the finger (-1 off the cube): its arrows win over a slightly nearer arrow
 * across the edge, whose cells are squeezed by the turn. [tappable] (from [tappableFaces]) leaves out
 * faces the tap can't have been meant for; null allows every face.
 *
 * [reachCells] is wider for Twist's face targets than for arrows.
 */
internal fun pickTarget(
    x: Float,
    y: Float,
    cellPx: Float,
    slopPx: Float,
    weights: FloatArray,
    hits: List<HitCandidate>,
    reachCells: Float = REACH_CELLS,
    under: Int = -1,
    tappable: BooleanArray? = null,
): Int {
    val reach = cellPx * reachCells + slopPx
    var best = -1
    var bestCost = Float.MAX_VALUE
    for (h in hits) {
        if (tappable != null && !tappable.getOrElse(h.face) { false }) continue
        val distance = hypot(h.x - x, h.y - y)
        if (distance >= reach) continue
        var cost = hitCost(distance, cellPx, weights.getOrElse(h.face) { 1f })
        if (under >= 0 && h.face != under) cost += cellPx * OTHER_FACE_COST
        if (cost < bestCost) { bestCost = cost; best = h.target }
    }
    return best
}
