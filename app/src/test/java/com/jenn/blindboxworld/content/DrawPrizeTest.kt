package com.jenn.blindboxworld.content

import com.google.gson.JsonParser
import com.jenn.blindboxworld.BuildConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class DrawPrizeTest {

    @Test fun onlyTheSeparateWorldTestAppStartsWithEveryCharacter() {
        assertEquals(BuildConfig.APPLICATION_ID == "com.jenn.blindboxworld.worldtest",
            BuildConfig.ALL_CHARACTERS_AVAILABLE)
    }

    @Test fun everyAccessoryClearsItsReceiptIncludingNearEdgesAndDanglingParts() {
        val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
        for (item in ACCESSORIES) {
            val data = File(assets, item.modelPath).readBytes()
            val length = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(12)
            val glb = JsonParser.parseString(String(data, 20, length, Charsets.UTF_8)).asJsonObject
            // All current wearable meshes are exported in a single, untransformed node.
            val node = glb.getAsJsonArray("nodes").single().asJsonObject
            assertTrue(item.id, node.keySet().all { it == "name" || it == "mesh" })
            val mesh = glb.getAsJsonArray("meshes")[node["mesh"].asInt].asJsonObject
            val positions = mesh.getAsJsonArray("primitives").map {
                val index = it.asJsonObject.getAsJsonObject("attributes")["POSITION"].asInt
                glb.getAsJsonArray("accessors")[index].asJsonObject
            }
            fun extent(axis: Int) = positions.maxOf { it.getAsJsonArray("max")[axis].asFloat } -
                positions.minOf { it.getAsJsonArray("min")[axis].asFloat }
            with(AccessoryReveal) {
                val scale = scale(extent(1))
                val bottom = CENTER_Y - extent(1) * scale / 2
                val front = CENTER_Z + extent(2) * scale / 2
                val label = labelY(bottom, front)
                val labelTop = label + LABEL_HEIGHT / 2
                val projectedBottom = bottom * (STAGE_DISTANCE - LABEL_Z) / (STAGE_DISTANCE - front)
                assertTrue(item.id, projectedBottom - labelTop >= .1199f)
                assertTrue(item.id, label - LABEL_HEIGHT / 2 >= -.55f)
            }
        }
    }

    @Test fun onlyPreviouslyCollectedFiguresTurnIntoCoins() {
        val saved = setOf(FIGURE_IDS.first())
        assertTrue(DrawPrize.Figure(saved.first()).isDuplicateFigure(saved))
        assertFalse(DrawPrize.Figure(FIGURE_IDS.last()).isDuplicateFigure(saved))
        assertFalse(DrawPrize.Wearable(ACCESSORIES.first()).isDuplicateFigure(saved))
        assertTrue(DUPLICATE_COINS in 1 until EXTRA_DRAW_COST)
    }

    @Test fun legacyDrawUsesLatestKnownFigureDateInLocalTime() {
        val zone = java.time.ZoneId.of("America/Los_Angeles")
        val stamp = java.time.Instant.parse("2026-11-25T02:15:00Z").toEpochMilli()
        val day = legacyFigureDrawDay(listOf(stamp, stamp - 86_400_000L), zone)
        assertEquals("2026-11-24", day)
        assertNull(drawCost(day, "2026-11-24", false, 9))
        assertEquals(1, drawCost(day, "2026-11-25", false, 9))
        assertNull(legacyFigureDrawDay(emptyList(), zone))
    }

    @Test fun dailySlotAndPaidExchangeAreMutuallyExclusive() {
        val day = "2026-11-24"
        assertEquals(1, drawCost(null, day, false, 1))
        assertNull(drawCost(null, day, false, 0))
        assertNull(drawCost(day, day, false, 100))
        assertNull(drawCost(day, day, true, 19))
        assertEquals(20, drawCost(day, day, true, 20))
        assertNull(drawCost(day, "2026-11-25", true, 20))
        assertEquals(1, drawCost(day, "2026-11-25", false, 20))
    }

    @Test fun anAccessoryDoesNotEndOneCoinStarterDraws() {
        var balance = 10
        val characters = mutableSetOf<String>()
        for (prize in listOf(DrawPrize.Wearable(ACCESSORIES.last()), DrawPrize.Figure(FIGURE_IDS.first()))) {
            val cost = requireNotNull(drawCost("today", "today", false, balance, hasCharacter = characters.isNotEmpty()))
            assertEquals(1, cost)
            assertNull(drawCost("today", "today", true, 99, hasCharacter = characters.isNotEmpty()))
            balance -= cost
            if (prize is DrawPrize.Figure) characters.add(prize.id)
        }
        assertEquals(8, balance)
        assertNull(drawCost("today", "today", false, balance, hasCharacter = characters.isNotEmpty()))
        assertEquals(20, drawCost("today", "today", true, 20, hasCharacter = characters.isNotEmpty()))
        assertEquals(1, drawCost("today", "tomorrow", false, balance, hasCharacter = characters.isNotEmpty()))
    }

    @Test fun regularDrawsKeepTheirAccessoryAndFigureOdds() {
        val starters = libraryUnlocks(emptySet())
        assertEquals(ACCESSORIES.take(3).map { it.id }.toSet(), starters)
        val random = Random(281)
        val accessories = (1..20000).count { DrawPrize.pick(emptySet(), starters, random) is DrawPrize.Wearable }
        assertTrue("Expected roughly 55% accessory draws, got $accessories/20000", accessories in 10700..11300)
    }

    @Test fun bothContainersDropAndPrioritizeNewAccessoriesUntilCatalogueIsComplete() {
        var unlocked = libraryUnlocks(emptySet())
        val ownedFigure = FIGURE_IDS.first()
        val random = Random(281)
        var figures = 0
        repeat(250) {
            when (val prize = DrawPrize.pick(setOf(ownedFigure), unlocked, random)) {
                is DrawPrize.Figure -> {
                    assertNotEquals(ownedFigure, prize.id)
                    figures++
                }
                is DrawPrize.Wearable -> {
                    if (unlocked.size < ACCESSORIES.size) assertFalse(prize.item.id in unlocked)
                    unlocked = unlocked + prize.item.id
                }
            }
        }
        assertTrue(figures > 0)
        assertEquals(ACCESSORIES.map { it.id }.toSet(), unlocked)
        val duplicates = (1..20000).count { DrawPrize.pick(FIGURE_IDS.toSet(), unlocked, random) is DrawPrize.Wearable }
        assertTrue("Expected 55% accessory draws with a full catalogue, got $duplicates/20000", duplicates in 10700..11300)
    }

    @Test fun paidDrawsSurviveRestartsIncludingPreviousFigureOnlySaves() {
        FIGURE_IDS.forEach { assertEquals(DrawPrize.Figure(it), DrawPrize.restore(it)) }
        ACCESSORIES.forEach {
            val prize = DrawPrize.Wearable(it)
            assertEquals(prize, DrawPrize.restore(prize.saveKey))
        }
        assertNull(DrawPrize.restore(null))
        assertNull(DrawPrize.restore("accessory/deleted"))
        assertNull(DrawPrize.restore("unknown"))
    }

    @Test fun savedOutfitsOnlyContainUnlockedItemsAndOneItemPerSlot() {
        val all = ACCESSORIES.map { it.id }.toSet()
        val starters = libraryUnlocks(setOf("removed"))
        assertEquals(starters, wearableOutfit(all + "unknown", starters))
        val outfit = wearableOutfit(all, all)
        assertEquals(ACCESSORIES.map { it.slot }.toSet().size, outfit.size)
        assertEquals(emptySet<String>(), wearableOutfit(emptySet(), all))
    }
}
