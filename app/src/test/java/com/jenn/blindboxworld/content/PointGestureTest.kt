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

    private fun hand(side: Float, openPalm: Boolean = false, pinch: Boolean = false): HandPose {
        fun joint(index: Index, x: Float, y: Float) =
            HandJoint(Vector3(side * x, y, 0f), Quat.identity(), index)
        return HandPose(listOf(
            joint(Index.PALM, 0f, 0f),
            joint(Index.INDEX_PROXIMAL, .036f, .015f),
            joint(Index.INDEX_TIP, .098f, .018f),
            joint(Index.THUMB_TIP, if (pinch) .097f else .026f, if (pinch) .018f else .064f),
            joint(Index.MIDDLE_TIP, if (openPalm) .115f else .028f, 0f),
            joint(Index.RING_TIP, .024f, -.015f)
        ))
    }

    @Test fun crossBodyPointsFromEitherHandFollowTheFinger() {
        val leftward = lateralPointDirection(hand(-1f), right)
        val rightward = lateralPointDirection(hand(1f), right)
        assertEquals(-1, combinedPointDirection(0, leftward))
        assertEquals(1, combinedPointDirection(rightward, 0))
        assertEquals(-1, combinedPointDirection(leftward, 0))
        assertEquals(1, combinedPointDirection(0, rightward))
        assertEquals(0, combinedPointDirection(rightward, leftward))
    }

    @Test fun pinchesOpenHandsForwardPointsAndMissingSkeletonDoNotTurn() {
        assertEquals(0, lateralPointDirection(hand(1f, pinch = true), right))
        assertEquals(0, lateralPointDirection(hand(1f, openPalm = true), right))
        assertEquals(0, lateralPointDirection(hand(1f), Vector3(0f, 0f, 1f)))
        assertEquals(0, lateralPointDirection(HandPose(emptyList()), right))
    }
}
