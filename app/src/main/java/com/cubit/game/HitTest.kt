package com.cubit.game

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
/** A tap is accepted within this many cell widths of a cell centre. */
private const val REACH_CELLS = 0.9f

/** Screen-space cost of a tap [distance] px from a cell centre. A sliver face costs extra, growing as it
 *  turns away, without ever becoming impossible to tap deliberately. */
internal fun hitCost(distance: Float, cellPx: Float, weight: Float): Float {
    val sliver = ((SLIVER - weight) / SLIVER).coerceIn(0f, 1f)
    return distance + cellPx * SLIVER_COST * sliver * sliver
}

/**
 * The target nearest to ([x], [y]) that is worth a tap, or -1.
 *
 * [cellPx] is one cell's on-screen width and [slopPx] the finger-sized margin, in pixels. [weights] is
 * indexed by face. Every visible cell is a candidate, so an imprecise tap can land in the gap between
 * cells and still find the arrow it was meant for. The sliver cost only chooses between targets that
 * are already inside the raw finger reach, so a deliberate tap on a sliver still works.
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
): Int {
    val reach = cellPx * reachCells + slopPx
    var best = -1
    var bestCost = Float.MAX_VALUE
    for (h in hits) {
        val distance = hypot(h.x - x, h.y - y)
        if (distance >= reach) continue
        val cost = hitCost(distance, cellPx, weights.getOrElse(h.face) { 1f })
        if (cost < bestCost) { bestCost = cost; best = h.target }
    }
    return best
}
