package com.jenn.blindboxworld.content

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class RoomPlacementTest {
    @Test fun switchingTheDisplayPreservesOtherCollectiblesAndTheirSpots() {
        val farShelf = RoomSpot(.55f, .416f, -4.12f)
        val nearShelf = RoomSpot(-.55f, .416f, -4.12f)
        val placements = mapOf("chosen" to farShelf, "other" to nearShelf)
        assertEquals(mapOf("previous" to farShelf, "other" to nearShelf),
            placements.switchDisplay("previous", "chosen"))
        assertEquals(mapOf("other" to nearShelf), placements.switchDisplay(null, "chosen"))
        assertEquals(placements, placements.switchDisplay("previous", "stored"))
        assertEquals(placements, placements.switchDisplay("previous", "previous"))
    }

    @Test fun storageRequiresExplicitPlacementAndPreservesShelfHeight() {
        assertNull(RoomSpot.decode(null))
        for (slot in SHELF_SLOTS) {
            val chosen = RoomSpot(slot.x, slot.y, slot.z)
            assertEquals(chosen, RoomSpot.decode(chosen.encode()))
        }
        assertNull(RoomSpot.decode("0,0"))
        assertNull(RoomSpot.decode("0,NaN,0"))
        assertNull(RoomSpot.decode("20,0,0"))
    }

    @Test fun shelfShortcutSkipsOccupiedSlots() {
        val chosen = mutableListOf<RoomSpot>()
        repeat(SHELF_SLOTS.size) {
            val next = requireNotNull(freeShelfSpot(chosen))
            assertFalse(next in chosen)
            chosen.add(next)
        }
        assertNull(freeShelfSpot(chosen))
    }

    @Test fun aimHitsEachShelfTierAndTheFloor() {
        for (height in listOf(.905f, .416f, .106f)) {
            val spot = requireNotNull(supportingPose(RoomSpot(1.3f, height + .24f, -3.64f), 0f, -.5f, -1f)).at
            assertEquals(height, spot.y, .0001f)
            assertEquals(-4.12f, spot.z, .0001f)
        }
        assertEquals(.002f, requireNotNull(supportingPose(RoomSpot(0f,1.6f,2f),0f,-1f,0f)).at.y, .0001f)
    }

    @Test fun pointingAcrossTheRoomReachesTheActualFloorAndMissesDoNotFloat() {
        val eye = RoomSpot(0f, 1.6f, 3f)
        assertNull(supportingPose(eye, 0f, 0f, -1f))
        assertNull(supportingPose(eye, 0f, -.01f, -1f))
        val farFloor = requireNotNull(supportingPose(eye, 0f, -1.598f, -6f, emptyList()))
        assertEquals(-3f, farFloor.at.z, .0001f)
    }

    @Test fun aPaintingFacesIntoTheRoomAndRestsFlushOnThePointedWall() {
        val eye = RoomSpot(0f, 1.6f, 0f)
        val east = requireNotNull(wallPose(eye, 1f, .1f, .2f, .08f))
        assertEquals(-90f, east.yaw, .001f)
        assertEquals(4.28f, east.at.x + .04f, .001f)
        assertEquals(1.6f + east.at.x*.1f, east.at.y, .001f)
        assertEquals(east.at.x*.2f, east.at.z, .001f)
        val across = requireNotNull(wallPose(eye, 0f, .05f, 1f, .04f))
        assertEquals(180f, across.yaw, .001f)
        assertEquals(4.39f, across.at.z + .02f, .001f)
        assertNull(wallPose(eye, -1f, 0f, 0f, .04f))
        assertNull(wallPose(eye, .2f, 1f, 0f, .04f))
    }

    @Test fun stationaryOptionsRespectOwnershipProtectionAndPersistOnlyOnConfirmation() {
        val storage = mutableMapOf<String, Any?>()
        val editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { self, method, args ->
            when (method.name) {
                "putString", "putInt", "putStringSet" -> { storage[args[0] as String] = args[1]; self }
                "remove" -> { storage.remove(args[0]); self }
                "apply" -> null
                else -> error("Unexpected editor call ${method.name}")
            }
        } as SharedPreferences.Editor
        val preferences = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getString" -> storage[args[0]] ?: args[1]
                "getStringSet", "getInt" -> storage[args[0]] ?: args[1]
                "contains" -> storage.containsKey(args[0])
                "edit" -> editor
                else -> error("Unexpected preference call ${method.name}")
            }
        } as SharedPreferences
        val room = RoomFurnishing(emptyList(), preferences)
        val bank = room.pieces.getValue("piggy-bank")
        val table = room.surfaces().first { it.id == "coffee-table" }
        assertFalse(room.fitsAt(bank, DecorPose(RoomSpot(table.x.endInclusive, table.y, -.32f),
            support = table.id), bank.id))
        assertFalse(room.fitsAt(bank, DecorPose(RoomSpot(4.21f, .002f, 0f)), bank.id))
        val machinePose = room.pose("machine")
        room.begin("machine")
        assertNull(room.carrying)
        room.buyOrCarry("machine", 9) { fail("The fixed machine must never cost coins to inspect") }
        assertNull(room.carrying)
        assertEquals(machinePose, room.pose("machine"))
        for (id in listOf("stand","record-player","piggy-bank")) {
            room.begin(id)
            assertNull(room.carrying)
            assertFalse(room.sell(id,10,emptySet()) { fail() })
        }
        for (piece in loftPieces.filter { it.movable }) {
            assertEquals(piece.id,3,room.placementOptions(piece.id,emptyList()).size)
        }
        for (id in listOf("chair","coffee-table","dining-table")) {
            val options = room.placementOptions(id,emptyList())
            for (i in options.indices) for (j in 0 until i) {
                val a = options[i].at
                val b = options[j].at
                assertTrue(id,kotlin.math.hypot(a.x-b.x,a.z-b.z) >= 2f)
            }
        }
        val lampOptions = room.placementOptions("mushroom",emptyList())
        assertEquals(3,lampOptions.map { it.support }.filter { it.isNotEmpty() }.distinct().size)
        val originalBank = room.spot("piggy-bank")
        for (id in listOf("unboxing-print","sofa","mushroom","coffee-table")) {
            val before = room.pose(id)
            room.begin(id)
            val options = room.placementOptions(id, emptyList())
            assertEquals(id,3,options.size)
            assertEquals(before,room.visualPose(id))
            assertFalse(room.putDown())
            if (id == "sofa") assertTrue(options.all { it.support.isEmpty() })
            assertTrue(room.selectOption(id,options.last(),emptyList()))
            assertTrue(room.putDown())
            assertEquals(options.last(),RoomFurnishing(emptyList(),preferences).pose(id))
        }
        assertEquals(originalBank,room.spot("piggy-bank"))
        assertTrue(room.needsBase("piggy-bank"))
        var balance = 10
        assertTrue(room.sell("mushroom",balance,emptySet()) { balance=it })
        assertEquals(13,balance)
        assertFalse(room.sell("mushroom",balance,emptySet()) { fail() })
        val restored = RoomFurnishing(emptyList(),preferences)
        assertFalse(restored.own("mushroom"))
        restored.buyOrCarry("mushroom",balance) { balance=it }
        assertEquals(7,balance)
        assertFalse(restored.visibleAtAim("mushroom"))
        val slot = restored.placementOptions("mushroom",emptyList()).first()
        assertTrue(restored.selectOption("mushroom",slot,emptyList()))
        assertTrue(restored.putDown())
        assertTrue(restored.visibleAtAim("mushroom"))
    }

    @Test fun arbitraryDraggedPositionsStayInsideAndSurviveReload() {
        val shifted = RoomSpot(.6f, 1.22f, 1.48f).moved(-1.33f, .42f, .18f)
        assertEquals(shifted, RoomSpot.decode(shifted.encode()))
        assertTrue(shifted.moved(99f,99f,99f).inside())
        assertTrue(shifted.moved(-99f,-99f,-99f).inside())
    }
}
