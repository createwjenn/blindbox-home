package com.jenn.blindboxworld.content

import java.io.DataInputStream
import java.io.File
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class CoastalSurfaceTest {
    private val worlds = listOf(File("src/main/assets/worlds"), File("app/src/main/assets/worlds")).first { it.isDirectory }

    @Test fun lakeReflectionRespondsToHeadPositionAndFallsFlowDownTheCliff() {
        var eye = com.pico.spatial.core.math.Vector3(0f, 0f, 0f)
        val lake = File(worlds, "niu-lai/valley/lake.bin").inputStream().buffered().use {
            ValleyLake(DataInputStream(it)) { eye }
        }
        val original = lake.uv.copyOf()
        eye = com.pico.spatial.core.math.Vector3(-3f, 0f, 2f)
        lake.shade(0f, SwimWake())
        assertTrue(original.indices.count { abs(original[it]-lake.uv[it])>.001f } > original.size/2)
        val still = lake.positions.copyOf()
        lake.shade(.5f, SwimWake())
        assertFalse(still.contentEquals(lake.positions))
        assertTrue(lake.uv.all { it.isFinite() && it in 0f..1f })

        val falls = File(worlds, "niu-lai/valley/waterfall.bin").inputStream().buffered().use {
            Waterfall(DataInputStream(it))
        }
        val bottom = falls.uv[1]
        val top = falls.uv.last()
        falls.shade(.25f, SwimWake())
        assertTrue(top > bottom)
        assertTrue(falls.uv[1] > bottom)
    }

    @Test fun gardenWaterMovesAcrossTheOldCutoffsAndReflectsSmoothlyWhenTurning() {
        val folder = File(worlds, "secret-capybara-toilet/garden-pond")
        var eye = com.pico.spatial.core.math.Vector3(0f, 1f, 0f)
        val pond = File(folder, "surface.bin").inputStream().buffered().use {
            ValleyLake(DataInputStream(it), WaterCapture.GARDEN) { eye }
        }
        val before = pond.positions.copyOf()
        pond.shade(.7f, SwimWake())
        for ((x,z) in listOf(-6f to 0f, -.8f to -10f, -1.5f to 4.9f)) {
            val moved = (before.indices step 3).any { i ->
                abs(before[i]-x)<.18f && abs(before[i+2]-z)<.18f &&
                    (pond.rgba[i/3*4+3].toInt() and 255)>40 && abs(before[i+1]-pond.positions[i+1])>.001f
            }
            assertTrue("Missing animated water across the former edge at ($x,$z)", moved)
        }
        // Crossing the back of the panorama must not make any triangle sample
        // a stripe from the opposite side of the reflection.
        val first = pond.uv.copyOf()
        eye = com.pico.spatial.core.math.Vector3(.03f, 1f, 0f)
        pond.shade(.7f, SwimWake())
        assertTrue(first.indices.all { abs(first[it] - pond.uv[it]) < .035f })
    }

    @Test fun villaWaterReachesTheWoodenFrameOnEverySide() {
        File(worlds, "tung-tung-tung/villa/shoreline.bin").inputStream().buffered().use { stream ->
            val data = DataInputStream(stream)
            val width = data.readInt()
            val height = data.readInt()
            val x0 = data.readFloat()
            val z0 = data.readFloat()
            val step = data.readFloat()
            val level = data.readFloat()
            val mask = ByteArray(width * height).also(data::readFully)
            // Independent points on the visible lip, in the 1152 x 576 source panorama.
            for ((u, v) in listOf(735 to 326, 795 to 324, 878 to 313, 1003 to 320,
                                  1032 to 342, 1084 to 402, 1000 to 414, 873 to 395)) {
                val angle = (u/1152.0-.75)*2*Math.PI
                val distance = level*kotlin.math.tan(v/576.0*Math.PI)
                val x = Math.round((distance*kotlin.math.cos(angle)-x0)/step).toInt()
                val z = Math.round((distance*kotlin.math.sin(angle)-z0)/step).toInt()
                assertTrue("Water stops before the frame at ($u,$v)",
                    x in 0 until width && z in 0 until height && (mask[z*width+x].toInt() and 255) > 120)
            }
        }
    }

    @Test fun captureRipplesPersistBrieflyAfterTheSwimmerLeaves() {
        for ((folder, capture) in listOf("tung-tung-tung/villa" to WaterCapture.VILLA,
                                          "tralalero-tralala/temple" to WaterCapture.TEMPLE,
                                          "secret-capybara-toilet/garden-pond" to WaterCapture.GARDEN)) {
            fun field() = File(worlds, "$folder/surface.bin").inputStream().buffered().use {
                ValleyLake(DataInputStream(it), capture) { com.pico.spatial.core.math.Vector3(0f, 1f, 0f) }
            }
            val water = field()
            val quiet = field()
            val center = water.positions.size/6*3
            val wake = SwimWake().apply {
                x = water.positions[center]; z = water.positions[center+2]
                immersion = 1f; moving = true
            }
            water.shade(1f, wake)
            for (time in listOf(1.25f, 2.5f)) {
                water.shade(time, SwimWake())
                quiet.shade(time, SwimWake())
                assertEquals(time > 2f, water.positions.contentEquals(quiet.positions))
                assertEquals(time > 2f, water.uv.contentEquals(quiet.uv))
            }
        }
    }

    @Test fun ringUsesTheMeasuredTreadAndFallsBackOutsideTheSurvey() {
        val floor = File(worlds,"strawberlina/decal-ground.bin").inputStream().buffered().use { DecalGround(DataInputStream(it)) }
        val here = floor.sample(.42f,-.9f,20f)
        assertTrue(abs(here + 1.029f) < .12f)
        assertEquals(20f,floor.sample(111f,-33f,20f),0f)
    }

    @Test fun bothCoastsHaveTravelingWavesAndKeepThePlayableCourtsDry() {
        for (name in listOf("strawberlina", "bananito")) {
            val coast=File(worlds,"$name/coast.bin").inputStream().buffered().use {
                CoastalWaves(DataInputStream(it),name=="bananito")
            }
            val xyz=coast.positions.copyOf()
            val rgba=coast.rgba.copyOf()
            coast.shade(1.8f,SwimWake())
            assertFalse(rgba.contentEquals(coast.rgba))
            var displaced=0
            for (i in xyz.indices step 3) {
                assertEquals(xyz[i],coast.positions[i],0f)
                assertEquals(xyz[i+2],coast.positions[i+2],0f)
                if (abs(coast.positions[i+1]-xyz[i+1])>.002f) displaced++
                if (name=="bananito") assertTrue(xyz[i+2] < -5f)
                else assertFalse(abs(xyz[i]-.42f)<.15f && abs(xyz[i+2]+.9f)<.15f)
            }
            assertTrue(displaced>xyz.size/8)
        }
    }
}
