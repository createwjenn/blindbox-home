package com.jenn.blindboxworld.content

import org.junit.Assert.*
import org.junit.Test

class RoomGuidesTest {
    @Test fun floorGuideAdvancesInOrderAndFinishesForSession() {
        val session = RoomDiscovery()
        for (id in listOf("stand", "machine", "record-player", "shop")) {
            assertEquals(id, session.nextSpot())
            session.visit(id)
        }
        assertNull(session.nextSpot())
        assertEquals("stand", RoomDiscovery().nextSpot())
    }

    @Test fun firstCharacterDrawsIgnoreDailyLimitButStillUseOneFreeCoin() {
        assertEquals(1, drawCost("today", "today", false, 1, hasCharacter = false))
        assertNull(drawCost("today", "today", false, 0, hasCharacter = false))
        assertNull(drawCost("today", "today", false, 1, hasCharacter = true))
        assertEquals(20, drawCost("today", "today", true, 20, hasCharacter = true))
    }

    @Test fun discoveryHidesOnlyVisitedSpotsAndResetsInANewSession() {
        val session = RoomDiscovery()
        session.visit("stand")
        assertTrue(session.hasVisited("stand"))
        assertFalse(session.hasVisited("shop"))
        assertFalse(RoomDiscovery().hasVisited("stand"))
    }

    @Test fun comfortArrivalEndsBothTravelAndAutomaticTurning() {
        val motion = RoomMotion()
        motion.observe(FloorPoint(0f, -0.73f), 0f)
        val end = FloorPoint(0f, -2.85f)
        assertTrue(motion.walkTo(end.x, end.z, 90f))
        motion.completeComfortTravel(end, 90f)
        assertEquals(end, motion.position)
        assertEquals(end, motion.lastArrival)
        assertNull(motion.goal)
        assertTrue(motion.framingTurnComplete)
        assertEquals(0f, motion.steerTowardStation(0f, 0.02f), 0f)
    }
}
