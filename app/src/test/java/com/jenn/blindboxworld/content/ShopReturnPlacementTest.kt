package com.jenn.blindboxworld.content

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.hypot

class ShopReturnPlacementTest {
    @Test fun shopReturnKeepsTheApproachPositionAndLooksAtTheLivingRoom() {
        val approach = requireNotNull(shortcutView("shop", DecorPose(CornerShop.at, CornerShop.yaw)))
        for (offset in listOf(-.3f, 0f, .3f)) {
            val view = viewReturningFromShop(approach.x + offset, approach.z)
            assertEquals(approach.x + offset, view.x, .001f)
            assertEquals(approach.z, view.z, .001f)
            val (dx, dz) = rotY(0f, -hypot(view.x, view.z), view.heading)
            assertEquals(0f, view.x + dx, .001f)
            assertEquals(0f, view.z + dz, .001f)
        }
    }

    @Test fun previewFitsARotatedSofaAndViewsAWallPrintFromInsideTheRoom() {
        val sofa = loftPieces.first { it.id == "sofa" }
        val pose = DecorPose(RoomSpot(0f, 0f, 0f), 90f)
        val eye = RoomSpot(0f,1.55f,3.6f)
        val view = requireNotNull(placementView(sofa,pose,eye,emptyList()))
        assertTrue(hypot(view.x,view.z) > sofa.width/2)
        val print = loftPieces.first { it.id == "slop-print" }
        val wall = DecorPose(requireNotNull(print.origin), print.baseYaw)
        val art = requireNotNull(placementView(print,wall,eye,emptyList()))
        assertTrue(art.z > wall.at.z + 1.5f)
        assertTrue(RoomFloor.isWalkable(FloorPoint(art.x,art.z)))
    }
}
