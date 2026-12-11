package com.cubit.game

import org.junit.Assert.assertEquals
import org.junit.Test

class HitTestTest {
    private val square = floatArrayOf(1f, 1f, 1f, 1f, 1f, 1f)

    @Test fun picksNearestCellWithinReach() {
        val hits = listOf(HitCandidate(1, 0, 100f, 100f), HitCandidate(2, 0, 160f, 100f))
        assertEquals(1, pickTarget(120f, 100f, 60f, 0f, square, hits))
        assertEquals(2, pickTarget(150f, 100f, 60f, 0f, square, hits))
    }

    @Test fun missesWhenNothingIsClose() {
        val hits = listOf(HitCandidate(1, 0, 0f, 0f))
        // 0.9 × 60 + 12 = 66 px of reach.
        assertEquals(-1, pickTarget(100f, 0f, 60f, 12f, square, hits))
    }

    @Test fun missesWhenThereAreNoTargets() {
        assertEquals(-1, pickTarget(0f, 0f, 60f, 12f, square, emptyList()))
    }

    @Test fun sliverDoesNotStealTapFromVisibleFace() {
        val weights = floatArrayOf(1f, 0.05f, 1f, 1f, 1f, 1f)
        val hits = listOf(HitCandidate(1, 0, 0f, 0f), HitCandidate(2, 1, 14f, 0f))
        // The sliver cell is 4 px away, the square-on cell 18 px, but the sliver is nearly edge-on.
        assertEquals(1, pickTarget(18f, 0f, 60f, 12f, weights, hits))
    }

    @Test fun sliverStillWorksWhenTappedDeadOn() {
        val weights = floatArrayOf(1f, 0.05f, 1f, 1f, 1f, 1f)
        val hits = listOf(HitCandidate(1, 0, 50f, 0f), HitCandidate(2, 1, 4f, 0f))
        assertEquals(2, pickTarget(5f, 0f, 60f, 12f, weights, hits))
    }

    @Test fun sliverIsTappableWhenItIsTheOnlyTargetInReach() {
        val weights = floatArrayOf(0f, 0f, 1f, 1f, 1f, 1f)
        val hits = listOf(HitCandidate(1, 0, 0f, 0f))
        // 60 px is inside the raw 66 px reach. The sliver penalty raises its cost to 96; that must not
        // veto the only candidate the player could have meant.
        assertEquals(1, pickTarget(60f, 0f, 60f, 12f, weights, hits))
    }

    @Test fun edgeOnFaceIsOutOfReachUnlessTapped() {
        val weights = floatArrayOf(0f, 0f, 1f, 1f, 1f, 1f)
        val hits = listOf(HitCandidate(1, 0, 0f, 0f))
        assertEquals(-1, pickTarget(70f, 0f, 60f, 12f, weights, hits))
        assertEquals(1, pickTarget(2f, 0f, 60f, 12f, weights, hits))
    }

    @Test fun twistReachExtendsBeyondArrowReach() {
        val hits = listOf(HitCandidate(1, 0, 0f, 0f))
        assertEquals(-1, pickTarget(70f, 0f, 60f, 12f, square, hits))
        assertEquals(1, pickTarget(70f, 0f, 60f, 12f, square, hits, reachCells = 1.5f))
    }

    // A face square-on, x 0..100, with its right edge at x = 100: four cells of 25 px (nearer than the cube's
    // middle, so wider than the 20 px mid-depth cell). Cell centres sit at 12.5, 37.5, 62.5 and 87.5.
    private val front = floatArrayOf(0f, 0f, 100f, 0f, 100f, 100f, 0f, 100f)
    private fun strip(width: Float) = floatArrayOf(100f, 0f, 100f + width, 0f, 100f + width, 100f, 100f, 100f)
    private fun outlines(vararg o: Pair<Int, FloatArray>) = arrayOfNulls<FloatArray>(6).also { a -> o.forEach { (f, q) -> a[f] = q } }

    /** Picks the way GameView does: the face under the finger, and slivers only when tapped on purpose. */
    private fun tapAt(x: Float, y: Float, weights: FloatArray, outlines: Array<FloatArray?>, hits: List<HitCandidate>): Int {
        val under = faceUnder(x, y, outlines)
        return pickTarget(x, y, 20f, 12f, weights, hits, under = under, tappable = tappableFaces(under, weights, outlines, 24f))
    }

    @Test fun faceUnderFindsTheFaceHoldingThePoint() {
        val o = outlines(0 to front, 1 to strip(30f))
        assertEquals(0, faceUnder(50f, 50f, o))
        assertEquals(1, faceUnder(110f, 50f, o))
        assertEquals(-1, faceUnder(140f, 50f, o))
        assertEquals(-1, faceUnder(50f, -5f, o))
        // Either winding works.
        assertEquals(0, faceUnder(50f, 50f, outlines(0 to floatArrayOf(0f, 0f, 0f, 100f, 100f, 100f, 100f, 0f))))
    }

    @Test fun narrowestWidthIsAnEdgeOnFacesThickness() {
        assertEquals(100f, narrowestWidth(front), 0.01f)
        assertEquals(3f, narrowestWidth(strip(3f)), 0.01f)
        // A slanted strip: its thickness, not its height on screen.
        assertEquals(6f / kotlin.math.sqrt(2f), narrowestWidth(floatArrayOf(0f, 0f, 100f, 100f, 106f, 100f, 6f, 0f)), 0.05f)
    }

    @Test fun tapNearAnEdgeIgnoresAHairlineSliverBeyondIt() {
        // The reported case: one face square-on, a hairline of the next face showing beyond its edge.
        val weights = floatArrayOf(1f, 0.02f, 0f, 0f, 0f, 0f)
        val o = outlines(0 to front, 1 to strip(3f))
        val hits = listOf(HitCandidate(1, 0, 87.5f, 12.5f), HitCandidate(2, 1, 100.4f, 12.5f))
        // Inside the front face, just short of its edge: the sliver's cell is nearer, but it's the front arrow.
        assertEquals(1, tapAt(99.5f, 12.5f, weights, o, hits))
        // Right on the hairline, or just past the cube: still the front arrow, never the sliver.
        assertEquals(1, tapAt(101f, 12.5f, weights, o, hits))
        assertEquals(1, tapAt(104f, 12.5f, weights, o, hits))
        // Before, the nearest-cell rule handed all three to the sliver.
        for (x in floatArrayOf(99.5f, 101f, 104f)) assertEquals(2, pickTarget(x, 12.5f, 20f, 12f, weights, hits))
    }

    @Test fun hairlineSliverTakesNoTapsEvenAlone() {
        val weights = floatArrayOf(1f, 0.02f, 0f, 0f, 0f, 0f)
        val o = outlines(0 to front, 1 to strip(3f))
        assertEquals(-1, tapAt(101f, 12.5f, weights, o, listOf(HitCandidate(2, 1, 100.4f, 12.5f))))
    }

    @Test fun sliverWideEnoughToAimAtStillTakesATapOnIt() {
        val weights = floatArrayOf(1f, 0.1f, 0f, 0f, 0f, 0f)
        val o = outlines(0 to front, 1 to strip(30f))
        val hits = listOf(HitCandidate(1, 0, 87.5f, 12.5f)) + listOf(103.75f, 111.25f, 118.75f, 126.25f).mapIndexed { i, x -> HitCandidate(10 + i, 1, x, 12.5f) }
        assertEquals(11, tapAt(112f, 12.5f, weights, o, hits))
        // But not from the front face beside it.
        assertEquals(1, tapAt(98f, 12.5f, weights, o, hits))
    }

    @Test fun faceUnderFingerBeatsASqueezedNeighbour() {
        // The next face is half turned away (not a sliver): its first row sits 6.25 px past the edge.
        val weights = floatArrayOf(1f, 0.5f, 0f, 0f, 0f, 0f)
        val o = outlines(0 to front, 1 to strip(50f))
        val hits = listOf(HitCandidate(1, 0, 87.5f, 12.5f), HitCandidate(2, 1, 106.25f, 12.5f))
        assertEquals(1, tapAt(97f, 12.5f, weights, o, hits))
        assertEquals(2, tapAt(103f, 12.5f, weights, o, hits))
        // Off the cube the nearest wins, as before.
        assertEquals(2, tapAt(160f, 12.5f, weights, o, listOf(HitCandidate(2, 1, 143.75f, 12.5f))))
    }

    @Test fun faceUnderFingerStillLendsReachAcrossTheEdge() {
        // Nothing on the tapped face is near, so the arrow just across the edge of a face in view still answers.
        val weights = floatArrayOf(1f, 0.5f, 0f, 0f, 0f, 0f)
        val o = outlines(0 to front, 1 to strip(50f))
        assertEquals(2, tapAt(97f, 12.5f, weights, o, listOf(HitCandidate(2, 1, 106.25f, 12.5f))))
    }

    @Test fun faceWeightRunsFromSilhouetteToSquareOn() {
        assertEquals(0f, faceWeight(0f, 6f), 0.001f)
        assertEquals(1f, faceWeight(5f, 6f), 0.001f)
        assertEquals(0.21f, faceWeight(1.05f, 6f), 0.01f)
    }
}
