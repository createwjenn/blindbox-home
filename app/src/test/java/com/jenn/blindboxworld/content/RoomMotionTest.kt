package com.jenn.blindboxworld.content

import com.pico.spatial.tracking.controller.ControllerAction
import com.pico.spatial.tracking.controller.ControllerActionData
import com.pico.spatial.tracking.controller.ThumbstickValue

import org.junit.Assert.*
import org.junit.Test

class RoomMotionTest {
    @Test fun picoThumbsticksMoveAndTurnTogetherAndIgnoreRightY() {
        fun controller(x: Float, y: Float) = ControllerAction(
            false, false, false, false, false, false, false, false,
            false, false, 0f, false, 0f, false, true, ThumbstickValue(x, y))
        val room = RoomMotion()
        val input = room.input
        for (x in listOf(-.52f, .52f, 0f)) {
            input.onControllerAction(ControllerActionData(controller(0f, .8f), controller(x, 1f)))
            assertEquals(StickAxes(forward = .8f, turn = x), input.sample())
            val worldYaw = worldTurn(input.sample(), 0, 1f/90f)
            val roomStep = room.controls(1f/90f, true)
            assertEquals(worldYaw, roomStep.turn, .00001f)
            assertTrue(roomStep.forward > 0f)
            assertEquals(kotlin.math.sign(x), kotlin.math.sign(worldYaw), .0001f)
        }
        input.onControllerAction(ControllerActionData(controller(0f,0f), controller(0f,-1f)))
        assertEquals(StickAxes(), input.sample())
    }

    @Test fun wheelTravelMovesOnePointFiveMetresForTwoTicksAndStopsAcrossRefreshRates() {
        for (hz in listOf(45, 60, 72, 90, 120)) for (forward in listOf(true, false)) {
            ViewZoom.scroll(if (forward) 2f else -2f)
            var moved = 0f
            repeat(hz) { moved += ViewZoom.advance(1f/hz) }
            assertEquals(if (forward) 1.5f else -1.5f, moved, .00001f)
            assertEquals(0f, ViewZoom.advance(.05f), 0f)
        }
    }

    @Test fun anOpenMenuCancelsWalkingAndKeepsTheTrackedOrigin() {
        val motion = RoomMotion()
        val origin = FloorPoint(0f, -.73f)
        motion.observe(origin, 0f)
        assertTrue(motion.walkTo(0f, -2.85f))
        ViewZoom.scroll(1f)
        motion.park(origin, 30f)
        assertNull(motion.goal)
        assertFalse(motion.isNavigating)
        assertEquals(0f, ViewZoom.advance(.05f), 0f)
        assertEquals(origin, motion.position)
        assertEquals(30f, motion.heading, .001f)
        assertTrue(motion.walkTo(doorwayView.x,doorwayView.z,doorwayView.heading))
        assertEquals(FloorPoint(doorwayView.x, doorwayView.z), motion.goal)
    }

    @Test fun routedWalkMaintainsAFrameSpeedLimitAndReportsItsActualEndpoint() {
        val start = FloorPoint(0f, -.73f)
        val target = FloorPoint(0f, -2.85f)
        val motion = RoomMotion()
        motion.observe(start, 0f)
        assertTrue(motion.walkTo(target.x, target.z))
        var current = start
        repeat(600) {
            val next = motion.follow(current, .025f)
            assertTrue(current.distanceTo(next) <= .0251f)
            assertTrue(RoomFloor.isWalkable(next))
            motion.observe(next, 0f)
            current = next
        }
        assertTrue(current.distanceTo(target) < .002f)
        assertEquals(current, motion.lastArrival)
        assertNull(motion.goal)
        assertTrue(motion.status.startsWith("Arrived at"))
    }

    @Test fun aSecondTapOrAccidentalPadPressCannotReplaceTheAcceptedWalk() {
        val motion = RoomMotion()
        var position = FloorPoint(0f,-.73f)
        val goal = FloorPoint(0f,-2.85f)
        motion.observe(position, 0f)
        assertTrue(motion.walkTo(goal.x, goal.z))
        motion.input.pad = StickAxes(forward = 1f)
        ViewZoom.scroll(1f)
        repeat(400) {
            if (motion.routeActive) {
                assertFalse(motion.walkTo(doorwayView.x, doorwayView.z))
                assertFalse(motion.nudge(forward = 1f))
                assertEquals(goal, motion.goal)
                assertEquals(0f, motion.controls(.02f, true).forward, 0f)
                position = motion.follow(position, .025f)
                motion.observe(position, 0f)
            }
        }
        motion.input.pad = StickAxes()
        assertEquals(0f, motion.controls(.02f, true).forward, 0f)
        assertFalse(motion.routeActive)
        assertTrue(goal.distanceTo(motion.lastArrival!!) < .002f)
        assertTrue(motion.walkTo(doorwayView.x,doorwayView.z))
    }

    @Test fun aTurnInPlaceOwnsTheDestinationUntilTheStationFacesThePlayer() {
        val motion = RoomMotion()
        val here = FloorPoint(0f,-.73f)
        motion.observe(here, 0f)
        assertTrue(motion.walkTo(here.x,here.z,90f))
        assertNull(motion.goal)
        assertTrue(motion.routeActive)
        assertFalse(motion.walkTo(0f,-2.85f))
        repeat(120) { motion.steerTowardStation(0f, .02f) }
        assertFalse(motion.routeActive)
        assertTrue(motion.walkTo(0f,-2.85f))
    }

    @Test fun fadingAndCanceledTripsReopenNavigationOnlyWhenFinished() {
        val motion = RoomMotion()
        val start = FloorPoint(0f,-.73f)
        val goal = FloorPoint(0f,-2.85f)
        motion.observe(start, 0f)
        assertTrue(motion.walkTo(goal.x, goal.z, 90f))
        assertFalse(motion.walkTo(start.x, start.z))
        motion.completeComfortTravel(goal,90f)
        assertEquals(goal, motion.lastArrival)
        assertFalse(motion.routeActive)
        assertTrue(motion.walkTo(start.x,start.z))
        motion.cancelWalk()
        assertFalse(motion.routeActive)
        assertNull(motion.lastArrival)
        assertTrue(motion.walkTo(start.x,start.z))
    }

    @Test fun turningDuringTravelKeepsTheRouteAndReleasesAutoFacing() {
        val motion = RoomMotion()
        motion.observe(FloorPoint(0f, -.73f), 0f)
        assertTrue(motion.walkTo(0f, -2.85f, 90f))
        motion.handTurn = -1
        assertTrue(motion.controls(.02f, true).turn < 0f)
        motion.handTurn = 0
        motion.input.pad = StickAxes(turn = .5f)
        assertTrue(motion.controls(.02f, true).turn > 0f)
        assertEquals(FloorPoint(0f, -2.85f), motion.goal)
        assertTrue(motion.framingTurnComplete)
    }

    @Test fun aDiscreteTurnCompletesInFramesWithoutAddingATranslation() {
        val start = FloorPoint(-1.88f, 3.83f)
        val motion = RoomMotion()
        motion.observe(start, 0f)
        assertTrue(motion.nudge(turn = -1f))
        var angle = 0f
        repeat(100) {
            val delta = motion.controls(.01f, enableTurn = true)
            assertEquals(0f, delta.x, 0f)
            assertEquals(0f, delta.forward, 0f)
            angle += delta.turn
            motion.observe(start, -angle)
        }
        assertEquals(-20f, angle, .001f)
        assertEquals(start, motion.position)
        assertTrue(motion.status.contains("heading 20°"))
    }
}
