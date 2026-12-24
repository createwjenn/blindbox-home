package com.jenn.blindboxworld.content

import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandJoint.Index
import com.pico.spatial.tracking.hand.HandPose
import org.junit.Assert.assertEquals
import org.junit.Test

class PointGestureTest {
    private val right = Vector3(1f, 0f, 0f)

    private fun hand(side: Int, overrides: Map<Index, Vector3?> = emptyMap()): HandPose {
        val joints = mutableMapOf(
            Index.PALM to Vector3(0f, 0f, 0f),
            Index.INDEX_PROXIMAL to Vector3(.036f, .015f, 0f),
            Index.INDEX_INTERMEDIATE to Vector3(.07f, .017f, 0f),
            Index.INDEX_TIP to Vector3(.102f, .02f, 0f),
            Index.THUMB_PROXIMAL to Vector3(.011f, .018f, 0f),
            Index.THUMB_DISTAL to Vector3(.018f, .044f, 0f),
            Index.THUMB_TIP to Vector3(.02f, .067f, 0f)
        )
        for ((root, bend, tip) in listOf(
            Triple(Index.MIDDLE_PROXIMAL, Index.MIDDLE_INTERMEDIATE, Index.MIDDLE_TIP),
            Triple(Index.RING_PROXIMAL, Index.RING_INTERMEDIATE, Index.RING_TIP),
            Triple(Index.LITTLE_PROXIMAL, Index.LITTLE_INTERMEDIATE, Index.LITTLE_TIP)
        )) {
            joints[root] = Vector3(.03f, 0f, 0f)
            joints[bend] = Vector3(.05f, -.01f, 0f)
            joints[tip] = Vector3(.025f, -.01f, .02f)
        }
        return HandPose(joints.mapNotNull { (id, original) ->
            val p = if (id in overrides) overrides[id] ?: return@mapNotNull null else original
            HandJoint(Vector3(p.x * side, p.y, p.z), Quat.identity(), id)
        })
    }

    @Test fun requiresInwardPointOnTheCorrectHand() {
        for (side in listOf(-1, 1)) {
            assertEquals(side, lateralPointDirection(hand(side), right, side, 0f))
            assertEquals(0, lateralPointDirection(hand(side), right, -side, 0f))
            assertEquals(0, lateralPointDirection(hand(side), Vector3(0f, 0f, 1f), side, 0f))
        }
        assertEquals(0, combinedPointDirection(1, -1))
    }

    @Test fun aStillOpenHandNeverStartsAnOrbitWhileNodding() {
        val latch = PointTurnLatch()
        val openHand = hand(1, listOf(Index.MIDDLE_TIP, Index.RING_TIP, Index.LITTLE_TIP)
            .associateWith { Vector3(.095f, -.02f, 0f) })
        for (i in 0..180) {
            val pitch = Math.toRadians((i - 90).toDouble())
            val axis = Vector3(kotlin.math.cos(pitch).toFloat(), 0f, 0f)
            val side = lateralPointDirection(openHand, axis, 1, 0f)
            assertEquals(0, latch.sample(side, i * 16L))
        }
    }

    @Test fun rejectsOpenPinchPinchingAndIncompletePoses() {
        val openPinch = mapOf(Index.THUMB_TIP to Vector3(.08f,.047f,0f))
        assertEquals(0, lateralPointDirection(hand(1, openPinch), right, 1, 0f))
        assertEquals(0, lateralPointDirection(hand(1), right, 1, .8f))
        for (tip in listOf(Index.MIDDLE_TIP, Index.RING_TIP, Index.LITTLE_TIP)) {
            assertEquals(0, lateralPointDirection(hand(1, mapOf(tip to Vector3(.085f,-.02f,0f))), right, 1, 0f))
        }
        assertEquals(0, lateralPointDirection(hand(1, mapOf(Index.THUMB_DISTAL to null)), right, 1, 0f))
        assertEquals(0, lateralPointDirection(hand(1, mapOf(Index.INDEX_TIP to Vector3(.07f,.04f,.03f))), right, 1, 0f))
    }
}
