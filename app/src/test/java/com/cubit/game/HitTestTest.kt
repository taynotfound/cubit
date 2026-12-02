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

    @Test fun faceWeightRunsFromSilhouetteToSquareOn() {
        assertEquals(0f, faceWeight(0f, 6f), 0.001f)
        assertEquals(1f, faceWeight(5f, 6f), 0.001f)
        assertEquals(0.21f, faceWeight(1.05f, 6f), 0.01f)
    }
}
