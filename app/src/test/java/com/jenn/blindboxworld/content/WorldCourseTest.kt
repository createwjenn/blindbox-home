package com.jenn.blindboxworld.content

import com.google.gson.JsonParser
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Test

class WorldCourseTest {

    @Test fun stereoCameraStopsAtTheFirstGapEvenIfTheFarBankAndEyeAreOnValidCells() {
        val map = WorldTerrain(1f, listOf(
            WorldCell(0,0,0f,Float.NaN,intArrayOf(1,-1,-1,-1)),
            WorldCell(1,0,0f,Float.NaN,intArrayOf(-1,0,-1,-1)),
            WorldCell(3,0,0f,Float.NaN,intArrayOf(-1,-1,-1,-1))
        ), emptyList(), 1f)
        val t = map.cameraFraction(0,.5f,.5f,3f,0f)
        val edge = .5f + t * 3f
        assertTrue(edge in 1.97f..1.99f)
        assertTrue(edge + .04f / WORLD_SCALE < 2f)
        assertEquals(1f, map.cameraFraction(0,.5f,.5f,1.3f,0f),.0001f)
        assertEquals(1f, map.cameraFraction(0,.5f,.5f,0f,0f),.0001f)
        assertTrue(map.cameraFraction(1,1.5f,.5f,-2f,0f) in .73f.. .75f)
    }

    @Test fun cameraSweepsTheCaptureOutsideTheWalkingGridAndIncludesLean() {
        for (id in FIGURE_IDS) {
            val t = terrain(id)
            val raw = t.capture!!
            val walker = WorldWalker(t, null)
            val angle = Math.toRadians(t.entryFacing(infoOf(id)).toDouble())
            val reach = kotlin.math.sqrt(FOLLOW_DISTANCE * FOLLOW_DISTANCE - FOCUS_DROP * FOCUS_DROP) / WORLD_SCALE
            val dx = -kotlin.math.sin(angle).toFloat() * reach
            val dz = -kotlin.math.cos(angle).toFloat() * reach
            assertTrue("$id entry crowding", t.cameraFraction(walker.cellIndex,walker.x,walker.z,dx,dz) > .85f)
            for (side in listOf(-.35f, .35f)) for (yaw in 0 until 360 step 15) {
                val (x,z) = rotY(side/WORLD_SCALE, 3.1f/WORLD_SCALE, yaw.toFloat())
                val limit = t.cameraFraction(walker.cellIndex,walker.x,walker.z,x,z)
                assertTrue("$id $yaw", limit > 0f && limit <= 1f)
                for (offset in listOf(-.04f, .04f)) {
                    val eye = Vector3(walker.x + x*limit + offset/WORLD_SCALE, walker.ground, walker.z + z*limit)
                    assertNotNull("$id $yaw", raw.hitCell(eye))
                }
            }
        }
    }

    @Test fun cardStaysAboveTheCharacterThroughTravelTurnsAndSwimming() {
        val offset = Vector3(0f, 1.34f, 0f)
        for (orbit in listOf(0f, 95f, 180f)) {
            val camera = EulerAngles(-42f, orbit, 0f).toQuat()
            for (yaw in listOf(0f, -95f, 180f)) {
                val rig = EulerAngles(11f, yaw, 3f).toQuat()
                val scale = .87f
                val card = characterCardPose(rig, scale, offset.y, camera)
                for (feet in listOf(Vector3(0f, 0f, 0f), Vector3(2f, .7f, -3f))) {
                    val center = feet + rig.rotateVector(card.position * scale)
                    assertTrue((center - (feet + offset)).length() < .001f)
                }
                for (axis in listOf(Vector3(0f, 1f, 0f), Vector3(0f, 0f, 1f))) {
                    assertTrue(((rig * card.rotation).rotateVector(axis) - camera.rotateVector(axis)).length() < .001f)
                }
            }
        }
    }

    private fun capturedTerrain(figure: String): WorldTerrain {
        val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
        val graph = JsonParser.parseReader(File(assets, WorldTerrain.navigationAsset(figure)).reader()).asJsonObject
        val nodes = graph.getAsJsonArray("nodes").map { value ->
            val row = value.asJsonArray
            WorldCell(row[0].asInt, row[1].asInt, row[2].asFloat,
                if (row[3].isJsonNull) Float.NaN else row[3].asFloat, IntArray(4) { row[4 + it].asInt })
        }
        val footing = WorldTerrain.footingAsset(figure)?.let { path ->
            File(assets, path).inputStream().buffered().use { DecalGround(java.io.DataInputStream(it)) }
        }
        return WorldTerrain(graph["cell"].asFloat, nodes, graph["pickups"].asJsonArray.map { it.asInt },
            graph["runSpeed"].asFloat, graph["spawnIndex"]?.asInt ?: 0, footGround = footing,
            pondLevel = WorldTerrain.gardenWaterLevel(figure, nodes))
    }

    private fun terrain(figure: String) = capturedTerrain(figure).playableInterior(figure)

    private fun route(terrain: WorldTerrain, from: Int, targets: Set<Int>,
                      accessible: (Int) -> Boolean = { true }): List<Int> {
        val previous = IntArray(terrain.cells.size) { -1 }
        val queue = ArrayDeque<Int>()
        queue.add(from)
        previous[from] = from
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            if (next in targets) {
                val result = ArrayList<Int>()
                var i = next
                while (i != from) { result.add(i); i = previous[i] }
                return result.asReversed()
            }
            for (link in terrain.cells[next].links) if (link >= 0 && previous[link] == -1 && accessible(link)) {
                previous[link] = next
                queue.add(link)
            }
        }
        error("No route to a remaining target")
    }

    @Test fun tralaleroKeepsALevelHorizonOnTheShelfAndInTheChannel() {
        val t = terrain("tralalero-tralala")
        val eye = Vector3(0f,1.6f,0f)
        val anchor = worldViewAnchor(eye,EulerAngles(0f,0f,0f).toQuat())
        val yaw = 180f - t.entryFacing(infoOf("tralalero-tralala"))
        val channel = t.cells.indexOfFirst { it.ix == -7 && it.iz == 5 }
        assertTrue(channel >= 0)
        for (i in listOf(t.spawnIndex, channel)) {
            val c = t.cells[i]
            val wet = c.water.isFinite()
            val y = if (wet) maxOf(c.ground, c.water-.197f) else c.ground
            val feet = t.origin + Vector3((c.ix+.5f)*t.cell, y, (c.iz+.5f)*t.cell)*WORLD_SCALE
            val height = WORLD_FOCUS_HEIGHT
            val focus = feet + Vector3(0f, height, 0f)
            val camera = anchor.follow(yaw, focus)
            val forward = camera.rotation.conjugate().rotateVector(Vector3(0f,0f,-1f))
            assertTrue("Arch must be ahead at cell ${c.ix},${c.iz}: $forward",
                forward.x < 0f && forward.z > 0f)
            assertEquals("Follow angle at cell ${c.ix},${c.iz}", 0f, forward.y, .0002f)
        }
    }

    @Test fun templeFishHaveRoomBetweenThem() {
        val fish = terrain("tralalero-tralala").pickupPositions
        assertEquals(30, fish.size)
        for (i in fish.indices) for (j in 0 until i) {
            val delta = fish[i] - fish[j]
            assertTrue("Fish $i and $j too close", hypot(delta.x, delta.z) >= .72f)
        }
    }

    @Test fun strawberlinaWalksAtLowSpeedAndRunsAtMostAtHerAuthoredTempo() {
        val walker = WorldWalker(terrain("strawberlina"), null)
        assertEquals("Walk", strawberlinaGait.clip(walker.pace(.38f), "Idle"))
        assertEquals("Run", strawberlinaGait.clip(walker.pace(TAP_TRAVEL_STRENGTH), "Walk"))
        assertEquals("Run", strawberlinaGait.clip(.54f,"Run"))
        assertEquals("Walk", strawberlinaGait.clip(.54f,"Walk"))
        assertTrue(strawberryGroundRate(walker.pace(TAP_TRAVEL_STRENGTH),"Run") in .65f..1f)
        assertEquals(1f, strawberryGroundRate(walker.pace(1f),"Run"), .001f)
    }

    @Test fun cappuccinaUsesHerWalkAndRunClipsAtTheirAuthoredSpeeds() {
        val walker = WorldWalker(terrain("ballerina-capuccina"), null)
        assertEquals("Walk", cappuccinaGait.clip(walker.pace(.38f), "Idle"))
        assertEquals("Walk", cappuccinaGait.clip(.55f, "Walk"))
        assertEquals("Run", cappuccinaGait.clip(.55f, "Run"))
        assertEquals("Run", cappuccinaGait.clip(walker.pace(TAP_TRAVEL_STRENGTH), "Walk"))
        assertEquals("Walk", cappuccinaGait.clip(cappuccinaGait.walkPace, "Run"))
        assertEquals("Run", cappuccinaGait.clip(cappuccinaGait.runPace, "Walk"))
    }

    @Test fun cappucinaLooksDownTheFlightAndCanCollectInBothRooms() {
        val id = "ballerina-capuccina"
        val t = terrain(id)
        assertTrue("Upper stair tread", t.spawn.z in -2.64f..-2.40f && t.spawn.y in -.34f..-.18f)
        val facing = t.entryFacing(infoOf(id))
        val eye = Vector3(0f,1.6f,0f)
        val anchor = worldViewAnchor(eye,EulerAngles(0f,0f,0f).toQuat())
        val focus = t.actorStart + Vector3(0f,WORLD_FOCUS_HEIGHT,0f)
        val camera = anchor.follow(180f-facing, focus)
        val view = camera.rotation.conjugate().rotateVector(Vector3(0f,0f,-1f))
        val (dx,dz) = rotY(0f,1f,facing)
        assertEquals(0f, view.y, .0001f)
        assertTrue("Facing the stairs", view.x*dx+view.z*dz > .99f)
        val beans = t.pickupPositions.map { (it-t.origin)/WORLD_SCALE }
        assertTrue("Library beans", beans.count { it.z > 1.45f } >= 10)
        assertTrue("Lounge beans", beans.count { it.x > .05f && it.z < -.4f } >= 5)
        assertTrue("Carpet trail", beans.count { it.x < 0f && it.z < 0f } >= 5)
        assertEquals(30,t.pickupCells.toSet().size)
        assertTrue("No beans behind her on the stairs",beans.none { it.z < t.spawn.z && it.x < 0f })
    }

    @Test fun niuLaiStandsOnTheVisibleBankAtAndBetweenCellCentres() {
        val valley = capturedTerrain("niu-lai")
        // Vertical intersections measured on the packaged bank triangles.
        val points = listOf(Triple(-6.78f, -3.42f, -1.647f), Triple(-6.755f, -3.407f, -1.636f),
            Triple(-6.45f, -2.25f, -1.989f))
        for ((x,z,y) in points) {
            val index = requireNotNull(valley.hitCell(Vector3(x,y,z)))
            assertFalse(valley.cells[index].water.isFinite())
            assertEquals(y, valley.bedAt(index,x,z), .065f)
        }
    }

    @Test fun tungAndStrawberlinaMatchAtWalkingTappingAndSprintingSpeeds() {
        val tung = WorldWalker(terrain("tung-tung-tung"), null)
        val strawberry = WorldWalker(terrain("strawberlina"), null)
        for (strength in listOf(.35f, .65f, TAP_TRAVEL_STRENGTH, 1f)) {
            assertEquals(strawberry.pace(strength), tung.pace(strength), .001f)
        }
        assertEquals(2.2f, tung.pace(1f), .001f)
    }

    @Test fun tungStartsOnTheDryGardenRoadLookingAtThePavilion() {
        val id = "tung-tung-tung"
        val t = terrain(id)
        assertEquals(-.78f,t.spawn.x,.001f)
        assertEquals(3.06f,t.spawn.z,.001f)
        assertFalse(t.cells[t.spawnIndex].water.isFinite())
        val yaw = t.entryFacing(infoOf(id))
        val (dx,dz) = rotY(0f,1f,yaw)
        val towardVilla = Vector3(-1.35f-t.spawn.x,0f,-.55f-t.spawn.z).normalize()
        assertTrue(dx*towardVilla.x+dz*towardVilla.z > .995f)
        val eye = Vector3(0f,1.6f,0f)
        val anchor = worldViewAnchor(eye,EulerAngles(0f,0f,0f).toQuat())
        val focus = t.actorStart+Vector3(0f,WORLD_FOCUS_HEIGHT,0f)
        val camera = anchor.follow(180f-yaw, focus)
        val forward = camera.rotation.conjugate().rotateVector(Vector3(0f,0f,-1f))
        assertTrue(forward.x*dx+forward.z*dz > .70f)
        val behind = camera.rotation.conjugate().rotateVector(eye-camera.position)-focus
        assertTrue(behind.x*dx+behind.z*dz < -1f)
    }

    @Test fun villaPondTreesStopTravelAndKeepLogsOnTheApproachSide() {
        val villa = terrain("tung-tung-tung")
        val reportedSpot = Vector3(1.748f,-.6f,-3.593f)
        assertNull(villa.hitCell(reportedSpot))
        assertNull(TapRoute(villa).floorTarget(reportedSpot))
        // Check the full walkable footprint against the island and forest edges.
        for (c in villa.cells) for (dx in listOf(0f,1f)) for (dz in listOf(0f,1f)) {
            val x = (c.ix+dx)*villa.cell
            val z = (c.iz+dz)*villa.cell
            assertTrue(x < .12f || z > -.62f-.23f*x)
        }
        for (i in villa.pickupCells) {
            val c = villa.cells[i]
            val x = (c.ix+.5f)*villa.cell
            val z = (c.iz+.5f)*villa.cell
            assertTrue("Log at $x,$z beside the pond trees", x <= -.43f || z >= -.056f-.23f*x)
        }
        assertTrue(villa.cells.any { it.water.isFinite() && it.water-it.ground >= .25f })
    }

    @Test fun villaKeepsALevelHorizonDuringContinuousOrbit() {
        val t = terrain("tung-tung-tung")
        val eye = Vector3(0f,1.6f,0f)
        val anchor = worldViewAnchor(eye,EulerAngles(0f,0f,0f).toQuat())
        var yaw = 0f
        for (step in 1..8) {
            repeat(45) { yaw += worldTurn(StickAxes(turn = 1f), 0, 1f/80f) }
            assertEquals(step*45f,yaw,.001f)
            for ((i,c) in t.cells.withIndex()) {
                if (i != t.spawnIndex && -1 !in c.links) continue
                val feet = t.origin + Vector3((c.ix+.5f)*t.cell,c.ground,(c.iz+.5f)*t.cell)*WORLD_SCALE
                val focus = feet + Vector3(0f,WORLD_FOCUS_HEIGHT,0f)
                val rotation = anchor.rotation(yaw)
                val camera = anchor.follow(yaw,focus)
                val actual = camera.rotation.conjugate().rotateVector(eye-camera.position)
                val offset = actual-focus
                val expected = rotation.conjugate().rotateVector((eye-anchor.position).normalize())
                val forward = camera.rotation.conjugate().rotateVector(Vector3(0f,0f,-1f))
                assertEquals("Turn $step at cell $i", 0f, forward.y, .0001f)
                assertEquals(FOCUS_DROP,offset.y,.001f)
                assertTrue((offset.normalize()-expected).length()<.001f)
                assertEquals(FOLLOW_DISTANCE, offset.length(), .002f)
                assertTrue((actual-focus).length()>ACTOR_HEIGHT*1.5f)
            }
        }
    }

    @Test fun worldTurnsRespondToPartialDeflectionAndHeldInputAtDifferentFrameRates() {
        for (hz in listOf(45, 60, 72, 90, 120)) {
            fun turn(x: Float, hand: Int = 0): Float {
                var angle = 0f
                repeat(hz) { angle += worldTurn(StickAxes(forward = 1f, turn = x), hand, 1f / hz) }
                return angle
            }
            assertEquals(80f, turn(1f), .002f)
            assertEquals(-80f, turn(-1f), .002f)
            assertTrue(turn(.4f) in 20f..25f)
            assertEquals(0f, turn(-.12f), 0f)
            assertEquals(POINT_TURN_RATE, turn(0f, 1), .002f)
        }
    }

    @Test fun niuLaiStartsOnTheBankLookingIntoOpenWater() {
        val valley = terrain("niu-lai")
        assertFalse(valley.cells[valley.spawnIndex].water.isFinite())
        val facing = valley.entryFacing(infoOf("niu-lai"))
        val (dx,dz) = rotY(0f,1f,facing)
        val shoreDistance = valley.cells.filter { it.water.isFinite() }.minOf {
            hypot((it.ix+.5f)*valley.cell-valley.spawn.x, (it.iz+.5f)*valley.cell-valley.spawn.z)
        }
        assertTrue("The opening must be well up the dry bank", shoreDistance >= 4.8f)
        val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
        val cows = File(assets, "worlds/niu-lai/valley/cattle.json").reader().use { JsonParser.parseReader(it).asJsonArray }
        assertTrue("A nearby pasture cow must be in front of Niu", cows.any {
            val cow = it.asJsonObject
            val x = cow["x"].asFloat - valley.spawn.x
            val z = cow["z"].asFloat - valley.spawn.z
            val distance = hypot(x,z)
            val forwardFraction = (x*dx + z*dz)/distance
            !cow["afloat"].asBoolean && distance in 2f..6f &&
                kotlin.math.abs(cow["y"].asFloat - valley.spawn.y) < .65f &&
                forwardFraction in 0.78f..0.96f
        })
        val depths = (1..60).map { step ->
            val point = valley.spawn + Vector3(dx,0f,dz)*(step*valley.cell)
            valley.hitCell(point)?.let { i -> valley.cells[i].water - valley.cells[i].ground }
        }
        assertTrue("The opening bearing must lead over a continuous stretch of lake",
            depths.windowed(12).any { run -> run.all { it != null && it >= .12f } })
    }

    @Test fun valleyOpensBehindTheActorAcrossHeadingsAndSpreadsTheFlowers() {
        val t = terrain("niu-lai")
        val yaw = t.entryFacing(infoOf("niu-lai"))
        val (fx, fz) = rotY(0f, 1f, yaw)
        val forward = Vector3(fx, 0f, fz)
        val eye = Vector3(.3f, 1.6f, -.2f)
        val feet = t.actorStart
        val focus = feet + Vector3(0f, WORLD_FOCUS_HEIGHT, 0f)
        for (h in listOf(-135f, -40f, 0f, 75f, 165f)) {
            val head = EulerAngles(0f, h, 0f).toQuat()
            val anchor = worldViewAnchor(eye, head)
            val camera = anchor.follow(180f-yaw, focus)
            val facingInView = head.conjugate().rotateVector(camera.rotation.rotateVector(forward))
            assertTrue(facingInView.z < -.65f && abs(facingInView.x) < .01f)
        }
        val sites = t.pickupCells.map { t.cells[it] }
        assertEquals(30, sites.size)
        assertTrue(sites.count { !it.water.isFinite() } >= 8)
        for ((i, a) in sites.withIndex()) for (b in sites.drop(i+1))
            assertTrue(hypot((a.ix-b.ix)*t.cell, (a.iz-b.iz)*t.cell)*WORLD_SCALE > 2f)
        // At least one flower leads into the newly surveyed upstream reach.
        assertTrue(sites.any { it.ix <= -138 && it.water.isFinite() })
        val nearestSpacing = sites.map { a ->
            sites.filter { it !== a }.minOf { b -> hypot((a.ix-b.ix)*t.cell, (a.iz-b.iz)*t.cell)*WORLD_SCALE }
        }
        assertTrue(nearestSpacing.average() > 2.35)
        val closestToFalls = t.cells.filter { it.water-it.ground >= .26f }.minOf { c ->
            hypot((c.ix+.5f)*t.cell + 24.16f, (c.iz+.5f)*t.cell - 4.69f)*WORLD_SCALE
        }
        assertTrue(closestToFalls < 20.5f)
        assertEquals(8, sites.indices.map { pickupYaw("niu-lai", it).toInt()/45 }.toSet().size)
    }

    @Test fun everyValleyFlowerCanBeCollectedWithTheCowsInTheWay() {
        val t = terrain("niu-lai")
        val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
        val herd = File(assets, "worlds/niu-lai/valley/cattle.json").reader().use {
            JsonParser.parseReader(it).asJsonArray.map { entry ->
                val cow = entry.asJsonObject
                cow["x"].asFloat to cow["z"].asFloat
            }
        }
        // Reserve the cows' entire turning footprint, wave drift and bump displacement.
        // The approach also needs room for the swimmer between neighbouring cell centres.
        val clearance = t.cells.map { c ->
            herd.minOf { (x, z) -> hypot((c.ix + .5f) * t.cell - x, (c.iz + .5f) * t.cell - z) }
        }
        for (cell in t.pickupCells) assertTrue("Flower too close to a cow", clearance[cell] >= 1.05f)
        val figure = infoOf("niu-lai")
        val walker = WorldWalker(t, figure.swimNeckHeight!! * ACTOR_HEIGHT / figure.actorRigHeight / WORLD_SCALE)
        val collected = mutableSetOf<Int>()
        while (collected.size < WORLD_PICKUPS) {
            val targets = t.pickupCells.filterIndexed { index, _ -> index !in collected }.toSet()
            val path = route(t, walker.cellIndex, targets) { clearance[it] >= 1.04f }
            assertTrue("Flower unreachable from the current bank or water cell", path.isNotEmpty())
            follow(path, t, walker) { collected.add(it) }
        }
    }

    @Test fun tappedRoutesReachOffCentreGoalsWithoutPausingAtWaypoints() {
        for (figure in FIGURE_IDS) {
            val t = terrain(figure)
            val walker = WorldWalker(t, null)
            val route = TapRoute(t)
            for (i in t.pickupCells) {
                val c = t.cells[i]
                val hit = Vector3((c.ix + .55f) * t.cell, c.ground, (c.iz + .46f) * t.cell)
                val goal = requireNotNull(route.select(hit, walker))
                assertEquals(hit.x, goal.x, .00001f)
                assertEquals(hit.z, goal.z, .00001f)
                var frames = 0
                while (route.active && frames++ < 4000) {
                    val x = walker.x
                    val z = walker.z
                    route.advance(walker, if (frames % 3 == 0) .061f else .016f, 0f) {}
                    if (route.active) assertTrue("$figure stopped on way to $i", walker.x != x || walker.z != z)
                }
                assertFalse("$figure timed out at $i", route.active)
                assertEquals("$figure destination x at $i", hit.x, walker.x, .00002f)
                assertEquals("$figure destination z at $i", hit.z, walker.z, .00002f)
                assertEquals(i, walker.cellIndex)
            }
        }
    }

    private fun straightCourse() = WorldTerrain(1f, List(9) { i ->
        WorldCell(i, 0, 0f, Float.NaN, intArrayOf(if (i < 8) i + 1 else -1, i - 1, -1, -1))
    }, emptyList(), 8f)

    @Test fun heldStickAndTapRouteAdvanceEveryFrameAtTheSameRealTimeSpeed() {
        for (hz in listOf(45, 60, 72, 90, 120)) for (tap in listOf(false, true)) {
            val terrain = straightCourse()
            val walker = WorldWalker(terrain, null)
            val start = walker.x
            val route = TapRoute(terrain)
            val speed = walker.pace(if (tap) TAP_TRAVEL_STRENGTH else 1f)
            if (tap) requireNotNull(route.select(Vector3(7.5f, 0f, .5f), walker))
            repeat(hz) {
                val before = walker.x
                if (tap) route.advance(walker, 1f/hz, 0f) {}
                else walker.advance(1f, 0f, 1f, 1f/hz, 0f) {}
                val metres = (walker.x - before) * WORLD_SCALE
                assertEquals("hz=$hz tap=$tap frame=$it", speed/hz, metres, .00001f)
            }
            assertEquals(speed, (walker.x - start) * WORLD_SCALE, .0001f)
        }
    }

    @Test fun movementReplayConsumesTheRemainderOfEveryWaypointFrame() {
        val terrain = WorldTerrain(1f, straightCourse().cells, listOf(8), 8f)
        val replay = WorldRouteReplay(terrain)
        val walker = WorldWalker(terrain, null)
        val start = walker.x
        repeat(90) {
            replay.advance(walker, 1f / 90f) {}
            assertEquals((it + 1) * 8f / 90f, (walker.x - start) * WORLD_SCALE, .0001f)
        }
    }

    @Test fun onlyTheOpeningHeadingAndManualOrbitMayRotateTheWorld() {
        val eye = Vector3(.2f, 1.7f, -.45f)
        val forward = Vector3(0f, 0f, -1f)
        val up = Vector3(0f, 1f, 0f)
        val t = terrain("tralalero-tralala")
        val walker = WorldWalker(t, null)
        for (heading in listOf(-125f, 0f, 93f)) for (orbit in listOf(0f, 67f, 180f)) {
            val yaw = EulerAngles(0f, heading, 0f).toQuat()
            val rig = WorldFollow(t, worldViewAnchor(eye, yaw * EulerAngles(35f, 0f, 0f).toQuat()))
            val start = rig.frame(walker, eye, orbit, 1f / 90)
            val level = EulerAngles(0f, -orbit, 0f).toQuat()
            for (pitch in listOf(90f, 61f, 12f, 0f, -5f, -25f, -45f, -73f, -90f)) {
                for (turn in listOf(0f, 110f, 180f)) {
                    val local = EulerAngles(0f, turn, 0f).toQuat() * EulerAngles(pitch, 0f, 23f).toQuat()
                    val camera = rig.frame(walker, eye, orbit, 1f / 90)
                    assertEquals(0f, (start.position - camera.position).length(), .0001f)
                    assertEquals(0f, (camera.rotation.rotateVector(up) - up).length(), .0001f)
                    val view = camera.rotation.conjugate() * yaw * local
                    for (axis in listOf(forward, up)) {
                        val expected = (level * local).rotateVector(axis)
                        assertEquals("pitch=$pitch turn=$turn", 0f, (expected - view.rotateVector(axis)).length(), .0001f)
                    }
                }
            }
        }
    }

    @Test fun physicalStepsLeanAndCrouchPassThroughEvenWithAStationaryCharacter() {
        val eye = Vector3(.2f, 1.7f, -.45f)
        val t = terrain("tralalero-tralala")
        val walker = WorldWalker(t, null)
        val rig = WorldFollow(t, worldViewAnchor(eye, EulerAngles(0f, 0f, 0f).toQuat()))
        val yaw = 180f - t.entryFacing(infoOf("tralalero-tralala"))
        val start = rig.frame(walker, eye, yaw, .01f)
        for (move in listOf(Vector3(.2f, -.45f, -.1f), Vector3(0f, .1f, -.5f), Vector3.ZERO)) {
            val frame = rig.frame(walker, eye + move, yaw, .01f)
            assertEquals(0f, (frame.position - start.position).length(), .0001f)
            val actual = frame.rotation.conjugate().rotateVector(eye + move - frame.position)
            val initial = start.rotation.conjugate().rotateVector(eye - start.position)
            assertEquals(0f, (actual - initial - start.rotation.conjugate().rotateVector(move)).length(), .0001f)
        }
    }

    @Test fun travelWaitsForALeadThenGlidesAndSettlesAtTheSameRateAcrossDisplays() {
        for (speed in listOf(.45f, 2.2f, 4.2f)) {
            var reference: List<Float>? = null
            for (hz in listOf(45, 60, 72, 90, 120)) {
                val glide = WorldGlide()
                val start = Vector3(3f, 0f, -5f)
                val dt = 1f / hz
                assertEquals(start, glide.advance(start, dt))
                val samples = mutableListOf<Float>()
                var previous = 0f
                for (i in 1..(3 * hz)) {
                    val travel = speed * minOf(2f, i * dt)
                    val x = glide.advance(start + Vector3(travel, 0f, 0f), dt).x - start.x
                    if (travel <= WORLD_LEAD) assertEquals(0f, x, .00001f)
                    assertTrue("speed=$speed hz=$hz frame=$i x=$x", x >= previous - .00001f && x <= travel + .00001f)
                    assertTrue("Too far behind: $travel vs $x", travel - x < .5f)
                    if (i == 2 * hz) assertTrue(x < travel && x > 0f)
                    if (i == 2 * hz + 1) assertTrue(x > previous)
                    if (i % (hz / 3) == 0) samples.add(x)
                    previous = x
                }
                assertEquals(2f * speed, previous, .00001f)
                if (reference == null) reference = samples
                else samples.forEachIndexed { i, x -> assertEquals("speed=$speed hz=$hz i=$i", reference[i], x, .0001f) }
            }
        }
    }

    @Test fun walkingWhileLookingAwayPreservesLocalMotionAndSettlesAtNormalSpacing() {
        val t = straightCourse()
        val walker = WorldWalker(t, null)
        val eye = Vector3(0f, 1.6f, 0f)
        val anchor = worldViewAnchor(eye, EulerAngles(0f, 0f, 0f).toQuat())
        val a = WorldFollow(t, anchor)
        val b = WorldFollow(t, anchor)
        // Look back along the course with space for a full boom on the +X side.
        val orbit = -90f
        val away = EulerAngles(47f, 160f, 0f).toQuat()
        val look = away.rotateVector(Vector3(0f, 0f, -1f))
        val first = a.frame(walker, eye, orbit, .01f)
        b.frame(walker, eye, orbit, .01f)
        for (i in 1..200) {
            if (i <= 100) walker.advance(1f, 0f, .85f, .01f, 0f) {}
            val lean = Vector3(.21f, -.32f, .12f) * kotlin.math.sin(i * .07f)
            val steady = a.frame(walker, eye, orbit, .01f)
            val live = b.frame(walker, eye + lean, orbit, .01f)
            assertEquals(0f, (live.position - steady.position).length(), .0001f)
            val facing = live.rotation.conjugate().rotateVector(look)
            assertEquals(0f, (facing - first.rotation.conjugate().rotateVector(look)).length(), .0001f)
        }
        val focus = t.origin + Vector3(walker.x, walker.support, walker.z) * WORLD_SCALE +
            Vector3(0f, WORLD_FOCUS_HEIGHT, 0f)
        val settled = a.frame(walker, eye, orbit, .01f)
        val offset = settled.rotation.conjugate().rotateVector(eye - settled.position) - focus
        assertEquals(FOLLOW_DISTANCE, offset.length(), .0001f)
        assertEquals(0f, (settled.position - WorldFollow(t, anchor).frame(walker, eye, orbit, .01f).position).length(), .0001f)
    }

    @Test fun liveGlideWithTurnsAndLeaningSweepsBothEyesFromTheWalkerInEveryWorld() {
        val eye = Vector3(.2f, 1.6f, -.1f)
        val head = EulerAngles(0f, -38f, 0f).toQuat()
        for (figure in FIGURES) {
            val t = terrain(figure.id)
            val walker = WorldWalker(t, figure.swimNeckHeight?.let { it * ACTOR_HEIGHT / figure.actorRigHeight / WORLD_SCALE })
            val replay = WorldRouteReplay(t)
            val anchor = worldViewAnchor(eye, head)
            val rig = WorldFollow(t, anchor)
            val dt = 1f / 72
            val caught = mutableSetOf<Int>()
            var frame = 0
            while (!replay.done && frame < 72 * 90) {
                val seconds = frame * dt
                val lean = Vector3(.44f * kotlin.math.sin(seconds), -.4f, .3f * kotlin.math.cos(seconds))
                val orbit = seconds * 65f
                val camera = rig.frame(walker, eye + lean, orbit, dt)
                val center = camera.rotation.conjugate().rotateVector(eye + lean - camera.position) - t.origin
                val dx = center.x / WORLD_SCALE - walker.x
                val dz = center.z / WORLD_SCALE - walker.z
                assertEquals("${figure.id} frame=$frame", 1f, t.cameraFraction(walker.cellIndex, walker.x, walker.z, dx, dz), .0003f)
                val up = Vector3(0f, 1f, 0f)
                assertEquals(0f, (camera.rotation.rotateVector(up) - up).length(), .0001f)
                replay.advance(walker, dt) { caught.add(it) }
                frame++
            }
            assertTrue("${figure.id}: route unfinished", replay.done)
            assertEquals(figure.id, WORLD_PICKUPS, caught.size)
        }
    }

    @Test fun hittingACaptureGapNeverRaisesOrLowersTheViewer() {
        val t = straightCourse()
        val walker = WorldWalker(t, null)
        val eye = Vector3(0f, 1.55f, 0f)
        val rig = WorldFollow(t, worldViewAnchor(eye, EulerAngles(0f, 0f, 0f).toQuat()))
        val focus = t.actorStart + Vector3(0f, WORLD_FOCUS_HEIGHT, 0f)
        val neutral = rig.anchor.follow(0f, focus)
        for (rise in listOf(0f, -.55f, .22f)) {
            val live = eye + Vector3(0f, rise, .6f)
            val camera = rig.frame(walker, live, 0f, .016f)
            assertTrue(camera.position.z > neutral.position.z)
            assertEquals(neutral.position.y, camera.position.y, .00001f)
            assertEquals(FOCUS_DROP + rise, live.y - camera.position.y - focus.y, .00001f)
        }
    }

    @Test fun roundActionsAppearTenSecondsAfterTheLastDestinationSelection() {
        var time = 4300L
        val round = WorldRound { time }
        round.play()
        repeat(3) {
            time += 9900
            round.updateIdleActions()
            assertFalse(round.actionsVisible)
            round.destinationSelected()
        }
        time += 9999
        round.updateIdleActions()
        assertFalse(round.actionsVisible)
        time++
        round.updateIdleActions()
        assertTrue(round.actionsVisible)
        time += 20000
        round.updateIdleActions()
        assertTrue(round.actionsVisible)
        round.destinationSelected()
        assertFalse(round.actionsVisible)
        round.stop(RoundPhase.PAUSED)
        time += 60000
        round.play()
        round.updateIdleActions()
        assertFalse(round.actionsVisible)
        time += 10001
        round.updateIdleActions()
        assertTrue(round.actionsVisible)
        round.reset()
        round.updateIdleActions()
        assertFalse(round.actionsVisible)
    }

    @Test fun tapsEscapeDeadEndsThroughANarrowBend() {
        val coordinates = listOf(0 to 0, 1 to 0, 2 to 0, 2 to 1, 2 to 2)
        val map = WorldTerrain(1f, coordinates.map { (x,z) ->
            WorldCell(x,z,0f,Float.NaN, intArrayOf(coordinates.indexOf(x+1 to z),
                coordinates.indexOf(x-1 to z), coordinates.indexOf(x to z+1), coordinates.indexOf(x to z-1)))
        }, emptyList(), 8f)
        val walker = WorldWalker(map, null)
        val route = TapRoute(map)
        for (frameTime in listOf(.011f,.016f,.039f,.074f)) {
            for (point in listOf(Vector3(2.98f,0f,2.99f), Vector3(.02f,0f,.03f))) {
                val goal = requireNotNull(route.select(point,walker))
                val start = walker.x to walker.z
                route.advance(walker,frameTime,0f) {}
                assertTrue(start != (walker.x to walker.z))
                repeat(400) {
                    route.advance(walker,frameTime,0f) {}
                    assertTrue(map.fitsFootprint(walker.cellIndex, walker.x, walker.z))
                }
                assertFalse(route.active)
                assertEquals(goal.x, walker.x, .00002f)
                assertEquals(goal.z, walker.z, .00002f)
            }
        }
    }

    @Test fun hoveringNeverQueuesOrReplacesAWaypoint() {
        val map = straightCourse()
        val walker = WorldWalker(map, null)
        val route = TapRoute(map)
        val hit = Vector3(2.4f, 0f, .52f)
        val preview = requireNotNull(route.floorTarget(hit))
        assertFalse(route.active)
        assertEquals(preview, route.select(hit, walker))
        val first = requireNotNull(route.leg)
        val distant = GroundPress(Vector3(.5f, 2f, .5f), Vector3(14f, -.15f, .5f))
        val edge = requireNotNull(route.beyondFloorTarget(distant, walker))
        assertEquals(first, requireNotNull(route.leg))
        assertEquals(edge, route.selectBeyondFloor(distant, walker))
    }

    @Test fun newTapChangesDirectionOnTheVeryNextFrame() {
        val walker = WorldWalker(straightCourse(), null)
        val route = TapRoute(straightCourse())
        requireNotNull(route.select(Vector3(5.5f, 0f, .5f), walker))
        route.advance(walker, .2f, 0f) {}
        val before = walker.x
        assertTrue(before > .5f)
        requireNotNull(route.select(Vector3(.5f, 0f, .5f), walker))
        assertEquals(before, requireNotNull(route.leg).start.x, 0f)
        assertNull(route.select(Vector3(-3f, 0f, -3f), walker))
        route.advance(walker, 1f / 72f, 0f) {}
        assertTrue(walker.x < before)
        repeat(20) { route.advance(walker, .05f, 0f) {} }
        assertFalse(route.active)
        assertEquals(.5f, walker.x, .0001f)
    }

    @Test fun edgeTapsKeepTheirAlongWallCoordinateAndFarTapsContinueForward() {
        val terrain = straightCourse()
        val walker = WorldWalker(terrain, null)
        val route = TapRoute(terrain)
        val edge = requireNotNull(route.select(Vector3(2.88f, 0f, .99f), walker))
        assertEquals(2.88f, edge.x, .00001f)
        assertTrue(terrain.fitsFootprint(edge.cell,edge.x,edge.z))
        route.clear()
        val far = requireNotNull(route.selectBeyondFloor(
            GroundPress(Vector3(.5f,2f,.5f),Vector3(14f,-.15f,.5f)),walker))
        assertEquals(8, far.cell)
        repeat(150) { route.advance(walker,.073f,0f) {} }
        assertEquals(far.x,walker.x,.00002f)
        assertEquals(far.z,walker.z,.00002f)
        assertFalse(route.active)
        route.clear()
        val shallow = requireNotNull(route.selectBeyondFloor(
            GroundPress(Vector3(8f,.2f,.5f), Vector3(-1f,.2f,.5f)),walker))
        assertEquals(0,shallow.cell)
    }

    @Test fun boundaryAndCornerDestinationsRemainReachableAcrossEveryWorld() {
        val random = kotlin.random.Random(147)
        for (id in FIGURE_IDS) {
            val terrain = terrain(id)
            val walker = WorldWalker(terrain,null)
            val route = TapRoute(terrain)
            val edges = terrain.cells.indices.filter { -1 in terrain.cells[it].links }
            repeat(50) {
                val index = edges.random(random)
                val c = terrain.cells[index]
                val x = (c.ix + if (random.nextBoolean()) .999f else .001f) * terrain.cell
                val z = (c.iz + if (random.nextBoolean()) .999f else .001f) * terrain.cell
                val goal = requireNotNull(route.select(Vector3(x,terrain.surfaceHeight(index,x,z),z),walker))
                assertTrue(terrain.fitsFootprint(goal.cell,goal.x,goal.z))
                var steps = 0
                while (route.active && steps++ < 5000) route.advance(walker,.039f,0f) {}
                assertEquals("$id edge $index x",goal.x,walker.x,.00002f)
                assertEquals("$id edge $index z",goal.z,walker.z,.00002f)
            }
        }
    }

    @Test fun strawberlinaStartsAboveTheGardenFacingEveryBerry() {
        val floor = terrain("strawberlina")
        val walker = WorldWalker(floor, null)
        val (fx,fz) = rotY(0f, 1f, floor.entryFacing(infoOf("strawberlina")))
        assertEquals(30, floor.pickupCells.distinct().size)
        for (id in floor.pickupCells) {
            val site = floor.cells[id]
            val dx = (site.ix+.5f)*floor.cell-walker.x
            val dz = (site.iz+.5f)*floor.cell-walker.z
            assertTrue("Strawberry $id behind the starting view", dx*fx + dz*fz > .13f)
            assertTrue("Strawberry $id too close to the camera", dx*dx + dz*dz > .62f*.62f)
            assertTrue(site.links.all { it >= 0 && -1 !in floor.cells[it].links })
        }
        assertEquals(-.06f, walker.x, .00001f)
        assertEquals(-1.26f, walker.z, .00001f)
        assertEquals(-.79754f, floor.cells[walker.cellIndex].ground, .001f)
        assertTrue(floor.fitsFootprint(walker.cellIndex, walker.x, walker.z))
        assertEquals(walker.support, floor.spawn.y, .001f)
        assertEquals(floor.origin.x + walker.x * WORLD_SCALE, floor.actorStart.x, .00001f)
        assertEquals(floor.origin.z + walker.z * WORLD_SCALE, floor.actorStart.z, .00001f)
        assertTrue(floor.capture!!.let { survey -> survey.cells[survey.spawnIndex].links.all { it >= 0 } })
        assertFalse(walker.cellIndex in floor.pickupCells)
        walker.collect(0f) { error("Strawberry collected before moving from the new spawn") }
    }

    @Test fun bananitoStartsOnTheCocktailDeckAndCannotWalkOntoTheExtrapolatedBeach() {
        val beach = terrain("bananito")
        val walker = WorldWalker(beach, null)
        assertEquals(-.06f, walker.x, .001f)
        assertEquals(-.30f, walker.z, .001f)
        assertEquals(-.65f, walker.ground, .001f)
        assertNull(beach.hitCell(Vector3(-1.1f, -1.35f, -10f)))
        repeat(800) { walker.advance(0f, -1f, 1f, 1f / 72, 0f) {} }
        assertTrue(walker.z > -4.08f)
        assertTrue(beach.cells.all { it.iz * beach.cell >= -4.08f })
    }

    @Test fun bananasAreScatteredAcrossOpenSandAndBothCounterFronts() {
        val t = terrain("bananito")
        val positions = t.pickupCells.map { i ->
            val p = t.cells[i]
            assertTrue("No clear approach to pickup $i", p.links.all { it >= 0 })
            Pair((p.ix + .5f) * t.cell, (p.iz + .5f) * t.cell)
        }
        val (deck, sand) = positions.partition { it.first > -1.1f }
        assertTrue(deck.count { it.second in -.81f..-.48f } >= 2)
        assertTrue(deck.count { it.second in -.04f..0.28f } >= 2)
        assertTrue(sand.all { (x, z) -> x in -3.8f..-1.1f && z in -3.75f..1.55f })
        assertTrue(sand.maxOf { it.second } - sand.minOf { it.second } > 4f)
        for ((i, p) in positions.withIndex()) for (q in positions.drop(i + 1)) {
            assertTrue("Bananas too close at $p and $q",
                hypot(p.first - q.first, p.second - q.second) * WORLD_SCALE >= 1.1f)
        }
    }

    @Test fun outerGroundIsReservedForTheCameraAndItemsHaveAnInteriorApproach() {
        for (id in FIGURE_IDS) {
            val t = terrain(id)
            val capture = t.capture!!
            val cells = capture.cells.associateBy { Triple(it.ix,it.iz,it.ground) }
            for (c in t.cells) assertTrue("$id walks on the capture rim",
                cells.getValue(Triple(c.ix,c.iz,c.ground)).links.all { it >= 0 })
            for (i in t.pickupCells) assertTrue("$id item on the walking boundary",
                t.cells[i].links.all { it >= 0 })
            val rimPoint = capture.cells.asSequence().filter { -1 in it.links }.map {
                Vector3((it.ix+.5f)*t.cell,it.ground,(it.iz+.5f)*t.cell)
            }.first { t.hitCell(it) == null }
            assertNull(TapRoute(t).floorTarget(rimPoint))
        }
    }

    @Test fun followDistanceAndFramingHoldWhileOrbitingAtTheInnerWalkingLimit() {
        val tracked = Vector3(0f,1.6f,0f)
        val anchor = worldViewAnchor(tracked,EulerAngles(0f,0f,0f).toQuat())
        for (id in FIGURE_IDS) {
            val t = terrain(id)
            for ((i,c) in t.cells.withIndex()) {
                if (-1 !in c.links) continue
                val nearEdge = t.legalPoint(i, (c.ix + if (c.links[0] < 0) .999f else .001f)*t.cell,
                    (c.iz + if (c.links[2] < 0) .999f else .001f)*t.cell)
                val x = nearEdge.x
                val z = nearEdge.z
                val feet = t.origin + Vector3(x,t.bedAt(i,x,z),z)*WORLD_SCALE
                val focus = feet + Vector3(0f, WORLD_FOCUS_HEIGHT, 0f)
                for (yaw in 0 until 360 step 30) {
                    val camera = anchor.follow(yaw.toFloat(),focus)
                    val framed = camera.position + camera.rotation.rotateVector(focus)
                    val forward = camera.rotation.conjugate().rotateVector(Vector3(0f,0f,-1f))
                    assertEquals("$id tilt at $i/$yaw", 0f, forward.y, .0002f)
                    assertEquals("$id guardrail boom at $i/$yaw", FOLLOW_DISTANCE,(framed-tracked).length(),.002f)
                    assertTrue("$id subject shifted at $i/$yaw", (framed-anchor.position).length()<.002f)
                }
            }
        }
    }

    @Test fun turningAtTheRailKeepsTheSubjectAnchoredAndAllowsPhysicalLean() {
        val eye = Vector3(.12f,1.48f,-.25f)
        val lean = Vector3(.22f,-.35f,.15f)
        for (heading in listOf(-73f,0f,140f)) {
            val head = EulerAngles(0f,heading,0f).toQuat()
            val anchor = worldViewAnchor(eye,head)
            for (yaw in 0 until 360 step 15) {
                val focus = Vector3(4.2f,.73f,-2.1f)
                val camera = anchor.follow(yaw.toFloat(),focus)
                val sceneFocus = camera.position + camera.rotation.rotateVector(focus)
                val throughHeadset = head.conjugate().rotateVector(sceneFocus-eye)
                assertEquals(0f, throughHeadset.x, .001f)
                assertEquals(-FOCUS_DROP, throughHeadset.y, .001f)
                assertTrue(throughHeadset.z < 0f)
                assertEquals(FOLLOW_DISTANCE, throughHeadset.length(), .001f)
                val leaned = head.conjugate().rotateVector(sceneFocus-(eye+lean))
                assertTrue((throughHeadset-leaned-head.conjugate().rotateVector(lean)).length()<.001f)
            }
        }
    }

    private fun follow(path: List<Int>, terrain: WorldTerrain, walker: WorldWalker, onPickup: (Int) -> Unit): Float {
        var seconds = 0f
        for (loc in path) {
            val node = terrain.cells[loc]
            val x = (node.ix + .5f) * terrain.cell
            val z = (node.iz + .5f) * terrain.cell
            var frames = 0
            while (abs(walker.x - x) > .0001f || abs(walker.z - z) > .0001f) {
                val dx = x - walker.x
                val dz = z - walker.z
                val distance = hypot(dx, dz)
                val dt = (distance * WORLD_SCALE / walker.pace(1f)).coerceAtMost(1f/72f)
                walker.advance(dx/distance, dz/distance, 1f, dt, 0f, onPickup)
                seconds += dt
                assertTrue("Blocked at cell $loc", ++frames <= 120)
            }
            assertEquals(loc, walker.cellIndex)
        }
        return seconds
    }

    @Test fun allEightCoursesFinishThroughActualContactBelowOneMinute() {
        for (figure in FIGURES) {
            val terrain = terrain(figure.id)
            assertEquals(WORLD_PICKUPS, terrain.pickupCells.distinct().size)
            val walker = WorldWalker(terrain, figure.swimNeckHeight?.let {
                it * ACTOR_HEIGHT / figure.actorRigHeight / WORLD_SCALE
            })
            val caught = mutableSetOf<Int>()
            val onPickup: (Int) -> Unit = { assertTrue(caught.add(it)) }
            walker.collect(0f, onPickup)
            var seconds = 0f
            while (caught.size < WORLD_PICKUPS) {
                val targets = terrain.pickupCells.filterIndexed { i, _ -> i !in caught }.toSet()
                val path = route(terrain, walker.cellIndex, targets)
                assertTrue("Missing collision on starting cell in ${figure.id}", path.isNotEmpty())
                seconds += follow(path, terrain, walker, onPickup)
            }
            assertTrue("${figure.id} took ${seconds}s", seconds <= 60)
            println("${figure.id}: ${caught.size} physical contacts in ${seconds}s")
        }
    }

    @Test fun holdingLeftFromTheThreeBanksEntersDeepWaterAndReturns() {
        for (id in listOf("secret-capybara-toilet", "niu-lai", "tralalero-tralala")) {
            val figure = infoOf(id)
            val terrain = terrain(id)
            if (id == "secret-capybara-toilet") assertEquals(2f, terrain.runSpeed, 0f)
            val neck = figure.swimNeckHeight!! * ACTOR_HEIGHT / figure.actorRigHeight / WORLD_SCALE
            val walker = WorldWalker(terrain, neck)
            val start = walker.x
            while (!walker.swimming || walker.waterDepth < neck) {
                val previousX = walker.x
                walker.advance(-1f, 0f, 1f, 1f/72, 0f) { }
                assertTrue("Blocked at the bank in $id", walker.x < previousX)
            }
            assertEquals(neck, terrain.cells[walker.cellIndex].water - walker.support, .0001f)
            while (walker.x < start) {
                val previousX = walker.x
                walker.advance(1f, 0f, 1f, 1f/72, 0f) { }
                assertTrue("Cannot climb out in $id", walker.x > previousX)
            }
            assertFalse(walker.swimming)
        }
    }

    @Test fun everySwimmingRigCanEnterNeckDeepWaterAndClimbOut() {
        for (figure in FIGURES.filter { it.hasWater }) {
            val terrain = terrain(figure.id)
            val neck = figure.swimNeckHeight!! * ACTOR_HEIGHT / figure.actorRigHeight / WORLD_SCALE
            val walker = WorldWalker(terrain, neck)
            val deep = terrain.cells.indices.filter {
                terrain.cells[it].water - terrain.cells[it].ground >= neck + .025f
            }.toSet()
            follow(route(terrain, walker.cellIndex, deep), terrain, walker) { }
            assertTrue(figure.id, walker.swimming)
            assertEquals(neck, terrain.cells[walker.cellIndex].water - walker.support, .0001f)
            val dry = terrain.cells.indices.filter { !terrain.cells[it].water.isFinite() }.toSet()
            follow(route(terrain, walker.cellIndex, dry), terrain, walker) { }
            assertFalse(figure.id, walker.swimming)
            assertEquals(walker.ground, walker.support, .0001f)
        }
    }

    @Test fun gardenPathEntersAnkleDeepWaterBeforeTheBodyFloats() {
        val map = terrain("secret-capybara-toilet")
        val walker = WorldWalker(map, .23f)
        var lastDepth = 0f
        val wadingDepths = mutableListOf<Float>()
        repeat(500) {
            walker.advance(-1f, 0f, .45f, 1/72f, 0f) { }
            val depth = (walker.waterLevel - walker.support).coerceAtLeast(0f)
            assertTrue(depth - lastDepth in -.001f.. .012f)
            if (depth > 0f && !walker.swimming) {
                wadingDepths += depth
                assertEquals(walker.ground, walker.support, .0001f)
            }
            lastDepth = depth
        }
        assertTrue(wadingDepths.any { it < .015f })
        assertTrue(wadingDepths.any { it in .10f.. .18f })
        assertTrue(walker.swimming)
        assertEquals(.23f, lastDepth, .001f)
    }

    @Test fun curvedGardenBankRaisesSwimmerOntoScannedMudAndPath() {
        val map = terrain("secret-capybara-toilet")
        val walker = WorldWalker(map, .23f)
        fun index(x: Int, z: Int) = map.cells.indexOfFirst { it.ix == x && it.iz == z }
        val formerSlope = map.cells[index(-9,17)]
        assertTrue("The former slanted bank must be underwater", formerSlope.water - formerSlope.ground > .20f)
        // Follow two transects across the curved bank in the source panorama.
        for ((wet, mud, z) in listOf(Triple(-8, 4, 6), Triple(-7, 8, -3))) {
            follow(route(map, walker.cellIndex, setOf(index(wet, z))), map, walker) { }
            assertTrue(walker.swimming)
            var frames = 0
            while (map.cells[walker.cellIndex].ix < mud) {
                walker.advance(1f, 0f, 1f, 1/72f, 0f) { }
                assertTrue("Could not leave pond at ($mud, $z)", ++frames < 200)
            }
            assertFalse(walker.swimming)
            assertTrue("Below the photographed bank", walker.support > -.64f)
        }
    }

    @Test fun bodyKeepsClearanceAtWallsAndCannotCutAnInsideCorner() {
        // L-shaped passage, with the north-east cell obstructed.
        val map = WorldTerrain(1f, listOf(
            WorldCell(0, 0, 0f, Float.NaN, intArrayOf(1, -1, 2, -1)),
            WorldCell(1, 0, 0f, Float.NaN, intArrayOf(-1, 0, -1, -1)),
            WorldCell(0, 1, 0f, Float.NaN, intArrayOf(-1, -1, -1, 0))
        ), emptyList(), 2f)
        val w = WorldWalker(map, null)
        repeat(100) { w.advance(-1f, 0f, 1f, .25f, 0f) { } }
        assertTrue("Body overlaps the west wall", w.x >= .43f)
        assertFalse("Body overlaps blocked corner", map.fitsFootprint(0, .9f, .9f))
        assertTrue("Wall slide along the clear lane", map.fitsFootprint(0, .92f, .5f))
    }

    @Test fun rewardThresholdsAndPaintingCutoff() {
        for ((time, coins) in listOf(0L to 30, 60_000L to 30, 60_001L to 20,
            119_999L to 20, 120_000L to 15, 180_000L to 15, 180_001L to 10,
            300_000L to 10, 300_001L to 6, Long.MAX_VALUE to 6)) {
            assertEquals(coins, worldRewardCoins(time))
        }
        assertTrue(earnsPainting(89_999))
        assertFalse(earnsPainting(90_000))
    }
}
