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

    private fun preferences(): SharedPreferences {
        val storage = mutableMapOf<String, Any?>()
        val editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { self, method, args ->
            when (method.name) {
                "clear" -> { storage.clear(); self }
                "putString", "putInt", "putStringSet", "putBoolean" -> { storage[args[0] as String] = args[1]; self }
                "remove" -> { storage.remove(args[0]); self }
                "apply" -> null
                else -> error("Unexpected editor call ${method.name}")
            }
        } as SharedPreferences.Editor
        val preferences = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getString" -> storage[args[0]] ?: args[1]
                "getStringSet", "getInt", "getBoolean" -> storage[args[0]] ?: args[1]
                "contains" -> storage.containsKey(args[0])
                "edit" -> editor
                else -> error("Unexpected preference call ${method.name}")
            }
        } as SharedPreferences
        return preferences
    }

    @Test fun resetRestartsOnboardingAndFirstDayDrawsEvenWithTheTesterPreviewEnabled() {
        val prefs = preferences()
        prefs.edit().putInt("coins", 83).putBoolean("homeIntroCompleted", true)
            .putStringSet("figures", FIGURE_IDS.toSet()).putString("displayed", "niu-lai")
            .putStringSet("roomFurniture", setOf("salon_gilt_frame")).putString("pendingPrize", "bananito")
            .putString("lastDrawDay", "today").putString("freeDay", "today").apply()

        resetPlayerProgress(prefs)
        assertEquals(10, prefs.getInt("coins", -1))
        assertFalse(prefs.getBoolean("homeIntroCompleted", false))
        assertTrue(ownedCharacters(prefs, previewAll = true).isEmpty())
        assertTrue(ownedCharacters(prefs, previewAll = false).isEmpty())
        for (key in listOf("displayed", "roomFurniture", "pendingPrize", "lastDrawDay", "freeDay")) {
            assertFalse(key, prefs.contains(key))
        }
        prefs.edit().putString("lastDrawDay", "today").putStringSet("accessories", setOf("new")).apply()
        fun nextDraw() = drawCost(prefs.getString("lastDrawDay", null), "today", false, 9,
            hasCharacter = ownedCharacters(prefs, previewAll = true).isNotEmpty())
        assertEquals(1, nextDraw())
        prefs.edit().putStringSet("figures", setOf("niu-lai")).apply()
        assertEquals(setOf("niu-lai"), ownedCharacters(prefs, previewAll = true))
        assertNull(nextDraw())
    }

    @Test fun everyUnlockedPaintingReplacesTheSelectedFrameOnItsActualMount() {
        for (source in loftPieces.filter { it.swappableArt }) {
            val prefs = preferences()
            prefs.edit().putStringSet("worldPaintings", FIGURE_IDS.toSet()).apply()
            val room = RoomFurnishing(emptyList(), prefs)
            for (painting in room.artworks) {
                room.openArtSwap(source.id)
                assertTrue(room.canSwapArt(painting.id))
                assertTrue(room.swapArt(painting.id))
                val reloaded = RoomFurnishing(emptyList(), prefs)
                assertFalse(source.id in reloaded.placedIds)
                assertTrue(source.id in reloaded.storedArtwork.map { it.id })
                assertTrue(painting.id in reloaded.placedIds)
                val mount = reloaded.pose(painting.id)
                val previous = room.pose(source.id)
                assertEquals(previous.at.y, mount.at.y, 0f)
                assertEquals(previous.yaw, mount.yaw, 0f)
                assertEquals(previous.wallTurns, mount.wallTurns)
                if (mount.yaw == -90f) {
                    assertEquals(previous.at.z, mount.at.z, 0f)
                    assertEquals(previous.at.x + source.mountingDepth, mount.at.x + painting.mountingDepth, .0001f)
                } else {
                    assertEquals(previous.at.x, mount.at.x, 0f)
                    assertEquals(previous.at.z - source.mountingDepth, mount.at.z - painting.mountingDepth, .0001f)
                }
                assertNull(room.selected)
                assertFalse(room.shopOpen)
                assertFalse(reloaded.moved(painting.id))
                room.openArtSwap(painting.id)
                assertTrue(room.swapArt(source.id))
                assertFalse(painting.id in room.placedIds)
            }
        }
    }

    @Test fun swapMenuOffersOtherOwnedArtAndTradesHangingPicturesAtTheirCenters() {
        val prefs = preferences()
        val room = RoomFurnishing(emptyList(), prefs)
        room.openArtSwap("unboxing-print")
        assertEquals(setOf("slop-print", "capybara-print", "ochre-canvas"), room.swapChoices.map { it.id }.toSet())
        assertFalse(room.canSwapArt("art:niu-lai"))
        val source = room.pose("unboxing-print")
        val former = room.pose("slop-print")
        assertTrue(room.swapArt("slop-print"))
        val reloaded = RoomFurnishing(emptyList(), prefs)
        assertEquals(source, reloaded.pose("slop-print"))
        assertEquals(former, reloaded.pose("unboxing-print"))
        assertTrue(reloaded.storedArtwork.isEmpty())
        assertEquals("unboxing-print", reloaded.artLibrary.first().id)
        reloaded.openArtSwap("slop-print")
        assertEquals("unboxing-print", reloaded.swapChoices.first().id)
        assertTrue(reloaded.swapArt("unboxing-print"))
        assertEquals(source, reloaded.pose("unboxing-print"))
    }

    @Test fun swappingOntoMovedRotatedArtKeepsItsMountAndStoresAnOversizedOutgoingFrame() {
        val prefs = preferences()
        val rotated = DecorPose(RoomSpot(2.8f, 2.7f, 4.34f), 180f, wallTurns = 1)
        prefs.edit().putString("decor.ochre-canvas", rotated.encode()).apply()
        val room = RoomFurnishing(emptyList(), prefs)
        room.openArtSwap("ochre-canvas")
        // The large ochre picture overlaps the neighbouring Slop print at the little Capybara print's mount.
        assertTrue(room.swapArt("capybara-print"))
        val restored = RoomFurnishing(emptyList(), prefs)
        val mount = restored.pose("capybara-print")
        assertEquals(rotated.at.x, mount.at.x, .0001f)
        assertEquals(rotated.at.y, mount.at.y, 0f)
        assertEquals(rotated.at.z + .077f, mount.at.z + .027f, .0001f)
        assertEquals(rotated.wallTurns, mount.wallTurns)
        assertEquals(rotated.yaw, mount.yaw, 0f)
        assertFalse("ochre-canvas" in restored.placedIds)
        assertTrue(restored.storedArtwork.any { it.id == "ochre-canvas" })
    }

    @Test fun aStoredOriginalWithAnOldPoseStaysHiddenWhenHangingAPurchasedFrame() {
        val prefs = preferences()
        val frame = Furnishing("gallery_oak_frame", "Medium blank canvas", .61f, .77f, .061f,
            wall = true, price = 10, category = "frame")
        prefs.edit().putStringSet("roomFurniture", setOf(frame.id))
            .putStringSet("storedRoomArt", setOf("slop-print"))
            .putString("decor.slop-print", DecorPose(RoomSpot(-.62f, 1.47f, -4.36f)).encode()).apply()
        val room = RoomFurnishing(listOf(frame), prefs)
        assertFalse(room.visibleAtAim("slop-print"))
        room.openArtSwap("unboxing-print")
        assertTrue(room.swapArt(frame.id))
        val reloaded = RoomFurnishing(listOf(frame), prefs)
        val original = loftPieces.single { it.id == "unboxing-print" }
        assertEquals(original.origin!!.y, reloaded.spot(frame.id).y, 0f)
        assertEquals(original.origin.z - original.mountingDepth, reloaded.spot(frame.id).z - frame.mountingDepth, .0001f)
        assertTrue(reloaded.visibleAtAim(frame.id))
        assertFalse(reloaded.visibleAtAim("unboxing-print"))
        assertFalse(reloaded.visibleAtAim("slop-print"))
    }

    @Test fun twoFramesOfOneDesignKeepIndependentPrintsAndMountsAfterReload() {
        val prefs = preferences()
        val frame = Furnishing("gallery_oak_frame", "Oak frame", .44f, .56f, .05f,
            wall = true, price = 10, category = "frame")
        var room = RoomFurnishing(listOf(frame), prefs)
        var coins = 30
        fun buyAndHang(): String {
            room.purchaseCopy(frame.id, coins) { coins = it }
            val id = requireNotNull(room.carrying)
            room.rotate(1)
            assertTrue(room.selectOption(id, room.placementOptions(id, emptyList()).first(), emptyList()))
            assertTrue(room.putDown())
            return id
        }
        val first = buyAndHang()
        val second = buyAndHang()
        val mounts = room.saved
        assertNotEquals(first, second)
        assertEquals(10, coins)
        assertNotEquals(mounts[first], mounts[second])
        for ((id, print) in listOf(first to "unboxing-print", second to "capybara-print")) {
            room.openArtSwap(id)
            assertTrue(room.swapArt(print))
            assertTrue(print in room.placedIds)
        }
        room = RoomFurnishing(listOf(frame), prefs)
        assertEquals(frame.asset, room.pieces.getValue(second).asset)
        assertEquals(mounts, room.saved)
        assertEquals(mapOf(first to "unboxing-print", second to "capybara-print"), room.framedArtwork)
        room.openArtSwap(first)
        assertFalse(room.canSwapArt(second))
        assertTrue(room.swapArt("slop-print"))
        room.openArtSwap(first)
        assertEquals("unboxing-print", room.swapChoices.first().id)
        assertTrue(room.swapArt("unboxing-print"))
        assertTrue(room.sell(second, coins, emptySet()) { coins = it })
        room = RoomFurnishing(listOf(frame), prefs)
        assertEquals(mapOf(first to "unboxing-print"), room.framedArtwork)
        assertEquals(mounts[first], room.pose(first))
        assertFalse(room.own(second))
        assertEquals(15, coins)
    }

    @Test fun additionalChairCanBeStoredPlacedOrRefundedWithoutMovingTheOriginal() {
        val prefs = preferences()
        var room = RoomFurnishing(emptyList(), prefs)
        val original = room.pose("chair")
        var coins = 24
        room.purchaseCopy("chair", coins) { coins = it }
        val second = requireNotNull(room.carrying)
        assertEquals(12, coins)
        room.cancel()
        room = RoomFurnishing(emptyList(), prefs)
        assertTrue(room.own(second))
        assertFalse(second in room.placedIds)
        room.purchaseCopy("chair", coins) { coins = it }
        val third = requireNotNull(room.carrying)
        assertEquals(0, coins)
        assertTrue(room.returnPurchase(coins) { coins = it })
        assertFalse(room.own(third))
        assertEquals(12, coins)
        room.purchaseCopy("chair", 0) { fail("Insufficient funds must not debit coins") }
        assertNull(room.carrying)
        room.buyOrCarry(second, coins) { fail("Placing an owned copy must be free") }
        assertTrue(room.selectOption(second, room.placementOptions(second, emptyList()).first(), emptyList()))
        assertTrue(room.putDown())
        assertEquals(original, room.pose("chair"))
        assertTrue(room.sell(second, coins, emptySet()) { coins = it })
        assertTrue("chair" in room.placedIds)
        assertEquals(18, coins)
    }

    @Test fun putBackRefundsOnlyTheActivePurchaseAndRestoresShopStock() {
        val prefs = preferences()
        val piece = Furnishing("test-chair", "Armchair", .6f,.8f,.7f, price=15, category="chair")
        var balance = 30
        val room = RoomFurnishing(listOf(piece),prefs)
        room.buyOrCarry(piece.id,balance) { balance=it }
        assertEquals(15,room.returnAmount)
        assertTrue(room.returnPurchase(balance) { balance=it })
        assertEquals(30,balance)
        assertFalse(room.own(piece.id))
        assertFalse(room.returnPurchase(balance) { fail() })
        room.buyOrCarry(piece.id,balance) { balance=it }
        room.cancel()
        room.begin(piece.id)
        assertEquals(0,room.returnAmount)
        assertTrue(room.own(piece.id))
        room.cancel()
        assertTrue(room.sell("mushroom",balance,emptySet()) { balance=it })
        val beforeRebuy = balance
        room.buyOrCarry("mushroom",balance) { balance=it }
        assertTrue(room.returnPurchase(balance) { balance=it })
        val reopened = RoomFurnishing(listOf(piece),prefs)
        assertTrue("mushroom" in reopened.sold)
        assertFalse("mushroom" in reopened.placedIds)
        assertEquals(beforeRebuy,prefs.getInt("coins",0))
    }

    @Test fun allShowroomProductsOfferThreeDistinctSitesWithRoomToUseThem() {
        val source = sequenceOf(java.io.File("src/main"), java.io.File("app/src/main")).first { it.isDirectory }
        val rows = com.google.gson.JsonParser.parseString(java.io.File(source, "assets/furniture/catalogue.json").readText()).asJsonArray
        val catalogue = rows.map { entry ->
            val r = entry.asJsonArray
            val category = r[2].asString
            Furnishing(r[0].asString, r[1].asString, r[5].asFloat, r[6].asFloat, r[7].asFloat,
                wall = category == "frame", tabletop = category in listOf("vase","sculpt","plant") ||
                    category == "lamp" && r[6].asFloat < 1f, price = r[4].asInt, category = category)
        }
        val room = RoomFurnishing(catalogue, preferences())
        val missing = mutableListOf<String>()
        for (piece in catalogue) {
            val options = room.placementOptions(piece.id, emptyList())
            if (options.map { it.at }.distinct().size != 3) missing += "${piece.id} (${options.size})"
            for (pose in options) {
                checkPreview(room,piece,pose)
                if (!piece.wall) assertTrue(piece.id, room.fitsAt(piece, pose, piece.id))
                assertTrue(room.placementCue(piece.id, pose).isNotBlank())
            }
        }
        assertTrue("Short of three legal sites: $missing", missing.isEmpty())
    }

    private fun checkPreview(room: RoomFurnishing, piece: Furnishing, pose: DecorPose) {
        val start = viewReturningFromShop(3.11f,2.54f)
        val blockers = roomHudOccluders(room,emptyList())
        val view = requireNotNull(placementView(piece,pose,RoomSpot(start.x,start.y,start.z),blockers)) { piece.id }
        assertEquals(start.y,view.y,0f)
        assertTrue(piece.id,RoomFloor.isWalkable(FloorPoint(view.x,view.z)))
        val (across,forward) = rotY(pose.at.x-view.x,pose.at.z-view.z,-view.heading)
        assertEquals(piece.id,0f,across,.001f)
        assertTrue(piece.id,forward < -1f)
        if (piece.wall) assertTrue(piece.id,kotlin.math.abs(view.heading-pose.yaw) <= 45f)
        val layout = FurnitureControlLayout(RoomSpot(view.x,view.y,view.z),blockers)
        val menu = requireNotNull(layout.menu(view.heading,.55f,listOf(placementVolume(piece,pose)))) { "Menu for ${piece.id} at $pose" }
        val rotate = requireNotNull(layout.rotate(view.heading,pose.at)) { "Rotate for ${piece.id} at $pose" }
        assertTrue(piece.id,menu.view.heading <= view.heading)
        assertTrue(piece.id,rotate.view.heading > view.heading)
    }

    @Test fun previewsFaceEveryRoomSiteWithTheMenuAndLeftRotationVisible() {
        val room = RoomFurnishing(emptyList(),preferences())
        RoomFloor.setFurnishings(room.obstacles())
        try {
            for (item in loftPieces.filter { it.movable }) {
                for (pose in room.placementOptions(item.id,emptyList())) checkPreview(room,item,pose)
            }
        } finally { RoomFloor.setFurnishings(null) }
    }

    @Test fun shopReturnKeepsTheMenuAndOneLeftRotationControlInView() {
        val view = viewReturningFromShop(3.11f,2.54f)
        val room = RoomFurnishing(emptyList(),preferences())
        val layout = FurnitureControlLayout(RoomSpot(view.x,view.y,view.z),roomHudOccluders(room,emptyList()))
        assertTrue(requireNotNull(layout.menu(view.heading,.55f,emptyList())).view.heading < view.heading)
        assertTrue(requireNotNull(layout.rotate(view.heading,null)).view.heading > view.heading)
    }

    @Test fun chairPlacementOffersLivingSpaceAndKeepsDisplacedFurniture() {
        val prefs = preferences()
        val item = Furnishing("test-chair","Armchair",.945f,.934f,.813f,category="chair",price=30)
        val room = RoomFurnishing(listOf(item),prefs)
        room.buyOrCarry(item.id,40) { assertEquals(10,it) }
        val options = room.placementOptions(item.id,emptyList())
        assertEquals(3,options.size)
        assertTrue(options.any { kotlin.math.hypot(it.at.x-2.1f,it.at.z+.33f)<1.9f })
        assertTrue(options.all { it.at.z >= -1.69f && kotlin.math.abs(it.at.x)<3.35f &&
            !(it.at.x>1.95f && it.at.z>2f) })
        assertFalse(room.chooseReplacement("arc-lamp",emptyList()))
        assertFalse(room.chooseReplacement("piggy-bank",emptyList()))
        assertFalse(room.chooseReplacement("chair",listOf(room.spot("chair").copy(y=.431f))))
        assertTrue(room.chooseReplacement("chair",emptyList()))
        room.rotate(-1)
        assertEquals(270f,room.replacementPose("chair",emptyList())!!.yaw,0f)
        assertFalse(item.id in room.placedIds)
        val savedSpot = room.spot("chair")
        assertTrue(room.confirmReplacement(emptyList()))
        assertNull(room.carrying)
        val reopened = RoomFurnishing(listOf(item),prefs)
        assertEquals(savedSpot,reopened.spot(item.id))
        assertEquals(270f,reopened.pose(item.id).yaw,0f)
        assertTrue(reopened.storedPieces.any { it.id=="chair" })
        assertFalse("chair" in reopened.placedIds)
        assertEquals(10,prefs.getInt("coins",0))
        reopened.begin("chair")
        assertTrue(reopened.chooseReplacement(item.id,emptyList()))
        reopened.cancel()
        assertTrue(item.id in reopened.placedIds)
        assertFalse("chair" in reopened.placedIds)
    }

    @Test fun switchingPreviewsDoesNotPlaceAndCancelNeverWritesAPose() {
        val prefs = preferences()
        val room = RoomFurnishing(emptyList(),prefs)
        for (id in listOf("unboxing-print","chair","mushroom","coffee-table")) {
            val start = room.pose(id)
            room.begin(id)
            val sites = room.placementOptions(id,emptyList())
            for (i in listOf(1,2,0,2)) {
                room.previewOption(sites[i],i)
                assertEquals(sites[i],room.viewedOption(room.placementOptions(id,emptyList())))
                assertEquals(start,room.pose(id))
                assertNull(room.target)
                assertFalse(room.putDown())
                assertFalse(room.selectOption(id,sites[(i+1)%3],emptyList()))
            }
            room.rotate(1)
            assertEquals(start,room.visualPose(id))
            assertEquals(sites[2].at,room.preview?.at)
            assertFalse(room.selectOption(id,sites[2],emptyList()))
            room.cancel()
            assertNull(room.preview)
            assertEquals(start,RoomFurnishing(emptyList(),prefs).pose(id))
        }
    }

    @Test fun rotationKeepsTheViewedSiteOrRequiresANewChoiceAndCommitsOnlyOnce() {
        val prefs = preferences()
        val room = RoomFurnishing(emptyList(),prefs)
        for (id in listOf("unboxing-print","chair-a")) {
            room.begin(id)
            val original = room.placementOptions(id,emptyList())[2]
            room.previewOption(original,2)
            repeat(4) {
                room.rotate(1)
                val sites = room.placementOptions(id,emptyList())
                val selected = room.viewedOption(sites)
                if (selected == null) {
                    assertFalse(room.selectOption(id,requireNotNull(room.preview),emptyList()))
                } else {
                    assertEquals(original.at,selected.at)
                    assertEquals(sites[2],selected)
                }
                assertFalse(room.putDown())
            }
            assertEquals(original,room.preview)
            assertTrue(room.selectOption(id,original,emptyList()))
            assertTrue(room.putDown())
            assertFalse(room.putDown())
            assertEquals(original,RoomFurnishing(emptyList(),prefs).pose(id))
        }
    }

    @Test fun eachOriginalPieceCanReturnToItsAuthoredPositionWhenNothingElseMoved() {
        val blocked = mutableListOf<String>()
        for (item in loftPieces.filter { it.movable }) {
            val room = RoomFurnishing(emptyList(),preferences())
            val start = room.pose(item.id)
            room.begin(item.id)
            val site = room.placementOptions(item.id,emptyList()).first()
            room.previewOption(site,0)
            assertTrue(room.selectOption(item.id,site,emptyList()))
            assertTrue(room.putDown())
            if (!room.prepareReset(item.id)) {
                blocked += item.id
                continue
            }
            assertTrue(room.putDown())
            assertEquals(start,room.pose(item.id))
            assertFalse(room.needsBase("piggy-bank"))
            assertFalse(room.needsBase("record-player"))
        }
        assertTrue("Unexpectedly blocked $blocked",blocked.isEmpty())
    }

    @Test fun resetCannotPutAChairOnAnotherItemMovedToItsOldSpace() {
        val prefs = preferences()
        val room = RoomFurnishing(emptyList(),prefs)
        val original = room.pose("chair-a")
        val next = room.placementOptions("chair-a",emptyList()).first()
        prefs.edit().putString("decor.chair-a",next.encode()).putString("decor.ottoman",original.encode()).apply()
        val reopened = RoomFurnishing(emptyList(),prefs)
        assertFalse(reopened.prepareReset("chair-a"))
        assertNull(reopened.carrying)
        assertEquals(next,reopened.pose("chair-a"))
    }

    @Test fun widenedDefaultRugContainsTheWholeDisplayStand() {
        val stand = loftPieces.first { it.id == "stand" }
        val rug = loftPieces.first { it.id == "wool-rug" }
        val s = stand.origin!!
        val r = rug.origin!!
        assertTrue(kotlin.math.abs(s.x-r.x)+stand.width/2 < rug.width/2)
        assertTrue(kotlin.math.abs(s.z-r.z)+stand.depth/2 < rug.depth/2)
        assertEquals(4.04f,r.x+rug.width/2,.001f)
    }

    @Test fun rotationPreviewsInPlaceAndRespectsRotatedBounds() {
        val room = RoomFurnishing(emptyList(),preferences())
        room.begin("chair")
        val before = room.pose("chair")
        room.rotate(1)
        assertEquals(before.copy(yaw=90f),room.visualPose("chair"))
        assertEquals(before,room.pose("chair"))
        val pose = room.inPlacePose(emptyList())!!
        assertEquals(90f,pose.yaw,0f)
        assertEquals(before.at,pose.at)
        val chair = room.pieces.getValue("chair")
        assertEquals(chair.depth,pose.widthOf(chair),0f)
        repeat(3) { room.rotate(1) }
        assertNull(room.inPlacePose(emptyList()))
        room.rotate(-1)
        assertTrue(room.selectInPlace(emptyList()))
        assertTrue(room.putDown())
        assertEquals(270f,room.pose("chair").yaw,0f)
        room.begin("unboxing-print")
        room.rotate(1)
        val wall = room.placementOptions("unboxing-print",emptyList()).first()
        val frame = room.pieces.getValue("unboxing-print")
        assertEquals(frame.height, wall.wallWidth(frame),0f)
        assertEquals(wall,DecorPose.decode(wall.encode()))
        assertEquals(0,DecorPose.decode("0.0,1.0,-4.0|0.0|")!!.wallTurns)
    }

    @Test fun stationaryOptionsRespectOwnershipProtectionAndPersistOnlyOnConfirmation() {
        val preferences = preferences()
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
            val choices = room.placementOptions(piece.id, emptyList())
            assertEquals(piece.id, 3, choices.map { it.at }.distinct().size)
            choices.forEach { pose ->
                assertTrue(room.placementCue(piece.id, pose).isNotBlank())
                if (pose.support.isNotEmpty()) assertEquals("On " + room.pieces.getValue(pose.support).title,
                    room.placementCue(piece.id, pose))
            }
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
        assertEquals(16,balance)
        assertFalse(room.sell("mushroom",balance,emptySet()) { fail() })
        val restored = RoomFurnishing(emptyList(),preferences)
        assertFalse(restored.own("mushroom"))
        restored.buyOrCarry("mushroom",balance) { balance=it }
        assertEquals(4,balance)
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
