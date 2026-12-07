package com.jenn.blindboxworld.content

import org.junit.Assert.*
import org.junit.Test

class RoomInteractionTest {
    @Test fun couchAndTurntableMenuEdgesClearTheObjectSilhouette() {
        val eye = RoomSpot(0f,1.55f,0f)
        for ((center, half) in listOf(
            RoomSpot(0f,.42f,-3.4f) to RoomSpot(1.53f,.42f,.55f),
            RoomSpot(0f,.99f,-1.8f) to RoomSpot(.23f,.20f,.19f)
        )) for (rotation in listOf(0f, 35f, 90f)) {
            val menu = decorMenuView(eye,center,half,rotation)
            val radius = kotlin.math.hypot(menu.x,menu.z)
            assertTrue(radius in .54f..1.351f)
            assertTrue(menu.y >= center.y)
            val side = kotlin.math.sign(menu.x)
            val innerEdge = kotlin.math.atan2(kotlin.math.abs(menu.x),-menu.z) -
                kotlin.math.atan2(DECOR_MENU_WIDTH*.5f,radius)
            for (x in listOf(-half.x,half.x)) for (z in listOf(-half.z,half.z)) {
                val (cx,cz) = rotY(x,z,rotation)
                val depth = -center.z-cz
                val clearsSide = innerEdge > kotlin.math.atan2(side*cx,depth)
                val projectedTop = eye.y + (center.y+half.y-eye.y)*radius/depth
                assertTrue(clearsSide || menu.y-.30f > projectedTop)
            }
        }
    }

    @Test fun reachIsMeasuredFromTheRotatedSurfaceRatherThanTheCenter() {
        val bounds = DecorBounds(RoomSpot(0f,.5f,0f), RoomSpot(1.5f,.5f,.2f))
        val pose = DecorPose(RoomSpot(0f,0f,0f),90f)
        assertTrue(bounds.nearby(RoomSpot(0f,1f,3.5f),pose,90f))
        assertFalse(bounds.nearby(RoomSpot(3.5f,1f,0f),pose,90f))
    }

    @Test fun wallArtGetsAReachableFrontViewEvenWhenTheFirstViewIsBlocked() {
        val bounds = DecorBounds(RoomSpot(0f,0f,0f), RoomSpot(.4f,.5f,.04f))
        val pose = DecorPose(RoomSpot(-.62f,1.47f,-4.36f))
        val eye = RoomSpot(-1.5f,1.55f,-2.35f)
        val view = requireNotNull(bounds.viewingSpot(eye,pose,0f,true) { at, _ -> at.x < -.8f })
        val point = FloorPoint(view.x,view.z)
        assertTrue(view.z > pose.at.z && view.x < -.8f)
        assertTrue(RoomFloor.isWalkable(point))
        assertTrue(RoomFloor.route(FloorPoint(eye.x,eye.z),point).isNotEmpty())
    }

    @Test fun selectingArtApproachesFromFarAwayAndBacksUpFromTheWall() {
        val bounds = DecorBounds(RoomSpot(0f,0f,0f), RoomSpot(.3f,.4f,.03f))
        val frame = DecorPose(RoomSpot(-.62f,1.47f,-4.36f))
        val far = RoomSpot(-1f,1.55f,.1f)
        val kept = requireNotNull(bounds.viewingSpot(far,frame,0f,true) { _, _ -> true })
        assertEquals(frame.at.x,kept.x,.0001f)
        assertEquals(frame.at.z + 2.5f,kept.z,.0001f)
        val close = RoomSpot(-.62f,1.55f,-3.2f)
        val backedUp = requireNotNull(bounds.viewingSpot(close,frame,0f,true) { _, _ -> true })
        assertTrue(backedUp.z-frame.at.z >= 2.49f)
    }

    @Test fun artworkPickerClearsBothWallsWhenOpenedAtAnAngleInACorner() {
        val walls = listOf(HudOccluder(4.26f,2f,0f,.045f,2.25f,4.55f),
            HudOccluder(0f,2f,-4.46f,4.40f,2.25f,.045f))
        val frame = DecorPose(RoomSpot(3.9f,1.6f,-4.36f))
        for (eye in listOf(RoomSpot(3f,1.55f,-2f), RoomSpot(3.5f,1.55f,-3.35f))) {
            val card = artPickerPlacement(eye,frame,walls)
            assertEquals(ART_PICKER_WIDTH,card.width,.001f)
            assertEquals(1.65f,kotlin.math.hypot(card.view.x-eye.x, card.view.z-eye.z),.001f)
            for (side in listOf(-1,1)) {
                val (dx,dz) = rotY(side*card.width/2,0f,card.view.heading)
                assertTrue(card.view.x+dx < 4.215f)
                assertTrue(card.view.z+dz > -4.415f)
            }
        }
    }

    @Test fun shopEntryRequiresArrivalAtTheFrontAndFacingTheShop() {
        val front = FloorPoint(CornerShop.at.x,CornerShop.at.z-1.85f)
        assertFalse(CornerShop.canEnter(null,front,0f,1f))
        assertFalse(CornerShop.canEnter(front,FloorPoint(0f,0f),0f,1f))
        assertFalse(CornerShop.canEnter(front,front,0f,-1f))
        assertTrue(CornerShop.canEnter(front,front,0f,1f))
    }

    @Test fun controlsAtDifferentDepthsSeparateAndMenuClearsTheOutlineBehindIt() {
        val eye = RoomSpot(0f,1.55f,0f)
        val layout = FurnitureControlLayout(eye, emptyList())
        val first = requireNotNull(layout.spot(RoomSpot(0f,1.55f,-2f),.24f))
        val second = requireNotNull(layout.spot(RoomSpot(0f,1.55f,-3f),.24f))
        val a = kotlin.math.atan2(first.view.y-eye.y,-first.view.z)
        val b = kotlin.math.atan2(second.view.y-eye.y,-second.view.z)
        assertTrue(kotlin.math.abs(a-b) > .20f || kotlin.math.abs(first.view.heading-second.view.heading)>12f)
        val outline = HudOccluder(1.4f,1.35f,-3f,.8f,.7f,.5f)
        val menu = requireNotNull(layout.menu(0f,.29f,listOf(outline)))
        val origin = com.pico.spatial.core.math.Vector3(eye.x,eye.y,eye.z)
        val end = com.pico.spatial.core.math.Vector3(menu.view.x,menu.view.y,menu.view.z)
        assertEquals(1f,outline.entry(origin,origin+(end-origin)*8f,.29f*8f),0f)
    }

    @Test fun retreatUsesReachableFloorInsteadOfFurnitureOrWall() {
        for(from in listOf(FloorPoint(0f,-.73f),FloorPoint(-2.96f,-2.89f),FloorPoint(-1.88f,3.83f))) {
            val destination=roomRetreat(from,FloorPoint(0f,1f))
            assertNotNull(destination)
            assertTrue(RoomFloor.isWalkable(destination!!))
            assertTrue(RoomFloor.route(from,destination).isNotEmpty())
            assertTrue(from.distanceTo(destination)>=.29f)
        }
    }
}
