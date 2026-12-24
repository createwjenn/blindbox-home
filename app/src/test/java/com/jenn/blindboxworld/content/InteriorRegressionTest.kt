package com.jenn.blindboxworld.content

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pico.spatial.core.math.Vector3
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

class InteriorRegressionTest {
    private val assets = sequenceOf(File("src/main/assets"),File("app/src/main/assets")).first(File::isDirectory)
    private fun header(file: File): JsonObject {
        val data = file.readBytes()
        val look = file.extension == "look"
        val bytes = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        return JsonParser.parseString(String(data, if (look) 4 else 20,
            bytes.getInt(if (look) 0 else 12), Charsets.UTF_8)).asJsonObject
    }

    private val products by lazy {
        JsonParser.parseString(File(assets,"furniture/catalogue.json").readText()).asJsonArray.map { row ->
            val r = row.asJsonArray
            Furnishing(r[0].asString,r[1].asString,r[5].asFloat,r[6].asFloat,r[7].asFloat,
                wall = r[2].asString == "frame",category = r[2].asString)
        }
    }

    private fun bounds(display: ShopDisplay, folder: String = "items"): HudOccluder {
        val doc = header(File(assets,"shop/$folder/${display.id}.glb"))
        val boxes = doc["meshes"].asJsonArray.flatMap { mesh ->
            mesh.asJsonObject["primitives"].asJsonArray.map {
                val index = it.asJsonObject["attributes"].asJsonObject["POSITION"].asInt
                doc["accessors"].asJsonArray[index].asJsonObject
            }
        }
        fun half(i: Int) = (boxes.maxOf { it["max"].asJsonArray[i].asFloat } -
                boxes.minOf { it["min"].asJsonArray[i].asFloat }) / 2f
        val side = display.yaw != 0f
        return HudOccluder(display.x,display.y + half(1),display.z,half(if (side) 2 else 0),half(1),half(if (side) 0 else 2))
    }

    @Test fun allShowroomItemsHaveClearControlsIncludingTheRightHandChair() {
        val displays = showroomDisplays(products)
        assertEquals(52, displays.size)
        val rows = displays.filter { it.y < .1f }.map { it.x }.distinct().sorted()
        assertEquals(2, rows.size)
        assertTrue(rows.last() - rows.first() >= 3.5f)
        val boxes = displays.associate { it.id to bounds(it) }
        val blockers = shopBoundaries() + boxes.values
        val rugs = products.filter { it.category == "rug" }.map { it.id }
        val floor = displays.filter { it.y < .1f && it.id !in rugs }.map { boxes.getValue(it.id) }
        for (display in displays) {
            val product = products.first { it.id == display.id }
            val target = boxes.getValue(display.id)
            val view = requireNotNull(inspectionView(display, product, boxes) { x,z ->
                x in -4.35f..5.25f && z in -7.1f..7f &&
                    floor.none { abs(x-it.x) < it.w+.22f && abs(z-it.z) < it.d+.22f }
            })
            assertEquals(display.id, display.yaw, view.heading, .001f)
            val (lateral, front) = rotY(view.x-display.x,view.z-display.z,-display.yaw)
            assertEquals(display.id,0f,lateral,.001f)
            assertTrue(display.id,front > 1.25f)
            val eye = Vector3(view.x,view.y,view.z)
            val end = Vector3(target.x,target.y,target.z)
            assertTrue("Blocked view of ${display.id}", boxes.values.none { it !== target && it.entry(eye,end,0f) < 1f })
            if (display.y < .1f && product.family != "rug") {
                val radius = hypot(target.w, target.d)
                assertTrue("Partial view of ${display.id}", boxes.values.none { it !== target && it.entry(eye,end,radius) < 1f })
            }
            if (product.category == "rug") {
                for (side in listOf(-.5f, .5f)) {
                    val sample = end + Vector3(side * target.w,0f,0f)
                    assertTrue("Chair obscures the rug", boxes.values.none { it !== target && it.entry(eye,sample,0f) < 1f })
                }
            }
            val card = shopPanelPlacement(eye,view.heading,blockers,product)
            if (product.family == "rug") assertTrue(card.view.y > eye.y)
            val center = Vector3(card.view.x,card.view.y,card.view.z)
            assertTrue("${display.id} too close: ${card.scale}",card.scale > .45f)
            for (side in listOf(-1,1)) for (up in listOf(-1,1)) {
                val (dx,dz) = rotY(side*.23f*card.scale,0f,card.view.heading)
                val corner = center+Vector3(dx,up*.49f*card.scale,dz)
                assertTrue("${display.id} button hidden",blockers.all { it.entry(eye,corner,0f) >= 1f })
            }
        }
    }

    @Test fun storefrontCardIncludingCloseClearsTheWindow() {
        val shop = CornerShop
        assertTrue(shop.menuCenterY - shop.menuHeight/2 > 0f)
        assertFalse(shop.coversDisplay(shop.at.x, shop.menuCenterY, shop.menuWidth, shop.menuHeight))
        val view = requireNotNull(shortcutView("shop", DecorPose(shop.at,shop.yaw)))
        val distance = hypot(view.x - shop.at.x,view.z - shop.at.z) - .12f
        assertTrue(atan2(view.y - shop.menuCenterY + shop.menuHeight/2,distance) < Math.toRadians(22.0))
    }

    @Test fun everyCatalogueProductCanBeInspectedInTheShowroom() {
        val displays = showroomDisplays(products).map { it.id }.toSet()
        val paintings = FIGURE_IDS.map { Furnishing("art:$it", it, .46f,.775f,.045f, wall=true, category="art") }
        val items = products + paintings + loftPieces.filter { it.movable }
        for (item in items) {
            val path = if (item.id in displays) "shop/items/${item.id}.glb" else previewAsset(item)
            val file = File(assets,path)
            assertTrue(path,file.isFile)
            assertTrue(path,triangles(header(file)) > 0)
            if (item.id in displays) continue
            val at = previewLocation(item,item.height)
            assertTrue(item.id, at.y >= 0f && at.y + item.height < 2.6f)
            assertTrue(item.id, at.x - item.width/2 > -4.53f && at.x + item.width/2 < 5.8f)
            assertTrue(item.id, at.z - item.depth/2 > -7.94f && at.z + item.depth/2 < 7.94f)
        }
    }

    @Test fun catalogueKeepsItsPageUntilTheTabChanges() {
        val position = CataloguePosition()
        position.page = 3
        position.show(LibrarySection.FURNITURE)
        assertEquals(3,position.page)
        position.show(LibrarySection.ART)
        assertEquals(0,position.page)
    }

    @Test fun niuKeepsTheValleySaveAndUsesTheNewRigAndPortrait() {
        val key = "niu-lai"
        assertEquals("Niu", nameOf(key))
        assertEquals(1, FIGURE_IDS.count { nameOf(it) == "Niu" })
        val actor = header(File(assets,"worlds/$key/actor.glb"))
        val shelf = header(File(assets,"figures/$key.glb"))
        for (model in listOf(actor, shelf)) {
            assertEquals("Niu", model["meshes"].asJsonArray[0].asJsonObject["name"].asString)
            val positions = model["accessors"].asJsonArray[0].asJsonObject
            assertEquals(0f, positions["min"].asJsonArray[1].asFloat, .0001f)
            assertEquals(infoOf(key).actorRigHeight, positions["max"].asJsonArray[1].asFloat, .0001f)
            assertTrue(triangles(model) in 100..2500)
        }
        assertEquals(triangles(shelf), triangles(actor))
        assertEquals(setOf("Walk","Run","Jump"), actor["animations"].asJsonArray.map {
            it.asJsonObject["name"].asString
        }.toSet())
        assertEquals("MASK", actor["materials"].asJsonArray[0].asJsonObject["alphaMode"].asString)
        val joints = actor["nodes"].asJsonArray.map { it.asJsonObject["name"].asString }
        assertTrue(joints.containsAll(listOf("Niu:Head","Niu:Neck","Niu:LegL","Niu:LegR")))
        assertEquals(3,File(assets,"accessory-motion/$key.bin").inputStream().use { it.read() })
        val art = File(assets,"furniture/painting_niu_lai.glb")
        val image = File(assets,"../res/drawable-nodpi/painting_niu_lai.jpg").readBytes()
        val doc = header(art)
        val view = doc["images"].asJsonArray[0].asJsonObject["bufferView"].asInt
        val bytes = art.readBytes()
        val offset = 28 + ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(12) +
            doc["bufferViews"].asJsonArray[view].asJsonObject["byteOffset"].asInt
        assertArrayEquals(image, bytes.copyOfRange(offset,offset+image.size))
    }

    @Test fun wardrobeFacesTheActualDisplayOrPlacedFigure() {
        val eye = RoomSpot(0f,1.55f,0f)
        for (source in listOf(RoomSpot(0f,0f,-2.42f),RoomSpot(-2f,.6f,1.7f))) {
            val panel = collectionPlacement(eye,DecorPose(source),emptyList(),LIBRARY_DISTANCE,LIBRARY_WIDTH_METERS)
            val at = panel.view
            assertEquals(LIBRARY_WIDTH_METERS,panel.width,.0001f)
            assertEquals(LIBRARY_DISTANCE,hypot(at.x,at.z),.0001f)
            assertEquals(0f,source.x*at.z-source.z*at.x,.0001f)
            assertTrue(source.x*at.x+source.z*at.z > 0)
        }
    }

    private fun triangles(doc: JsonObject) = doc["meshes"].asJsonArray.sumOf { mesh ->
        mesh.asJsonObject["primitives"].asJsonArray.sumOf { p ->
            doc["accessors"].asJsonArray[p.asJsonObject["indices"].asInt].asJsonObject["count"].asInt / 3
        }
    }

    @Test fun allWeatherStudiesUseTheOptimizedGeometry() {
        val base = File(assets,"collection-room.glb")
        val count = triangles(header(base))
        assertTrue(count < 220000)
        val looks = File(assets,"atmosphere").listFiles { f -> f.extension == "look" }!!
        assertEquals(8, looks.size)
        for (file in looks) assertEquals(file.name,count,triangles(header(file)))
    }

    @Test fun showroomKeepsDetailedModelsWithinReachAndCheaperDistantGeometry() {
        val full = File(assets,"shop/items").listFiles { f -> f.extension == "glb" }!!
        var near = 0
        var far = 0
        for (file in full) {
            val proxy = File(assets,"shop/distant/${file.name}")
            val fullTriangles = triangles(header(file))
            near += fullTriangles
            far += if (proxy.exists()) triangles(header(proxy)) else fullTriangles
        }
        assertTrue(far < near/2)
        assertTrue(triangles(header(File(assets,"shop/shop-interior.glb"))) < 22000)
    }

    @Test fun changingDetailPreservesPickVolumesAndGroundContact() {
        val displays = showroomDisplays(products).associateBy { it.id }
        val proxies = File(assets,"shop/distant").listFiles { f -> f.extension == "glb" }!!
        assertTrue(proxies.isNotEmpty())
        for (file in proxies) {
            val display = displays.getValue(file.nameWithoutExtension)
            val full = bounds(display)
            val far = bounds(display,"distant")
            assertEquals(display.id,full.w,far.w,.0001f)
            assertEquals(display.id,full.h,far.h,.0001f)
            assertEquals(display.id,full.d,far.d,.0001f)
            assertEquals(display.id,full.y,far.y,.0001f)
        }
    }

    @Test fun showroomLightingSurvivesDetailChanges() {
        fun checkSurface(doc: JsonObject) {
            val accessors = doc["accessors"].asJsonArray
            for (mesh in doc["meshes"].asJsonArray) for (entry in mesh.asJsonObject["primitives"].asJsonArray) {
                val part = entry.asJsonObject
                val material = doc["materials"].asJsonArray[part["material"].asInt].asJsonObject
                val attrs = part["attributes"].asJsonObject
                fun count(key: String) = accessors[attrs[key].asInt].asJsonObject["count"].asInt
                if (material.getAsJsonObject("extensions")?.has("KHR_materials_unlit") == true) {
                    assertEquals(count("POSITION"), count("COLOR_0"))
                } else {
                    // Transparent glass and polished metals keep view-dependent highlights.
                    assertTrue(material["alphaMode"]?.asString == "BLEND" ||
                        material["pbrMetallicRoughness"].asJsonObject["metallicFactor"].asDouble > .5)
                }
                if (material["pbrMetallicRoughness"].asJsonObject.has("baseColorTexture")) {
                    assertEquals(count("POSITION"), count("TEXCOORD_0"))
                }
            }
        }
        for (display in showroomDisplays(products)) {
            val full = header(File(assets,"shop/items/${display.id}.glb"))
            checkSurface(full)
            val proxy = File(assets,"shop/distant/${display.id}.glb")
            if (proxy.exists()) {
                val far = header(proxy)
                checkSurface(far)
                assertEquals(display.id, full["materials"], far["materials"])
            }
        }
        val room = header(File(assets,"shop/shop-interior.glb"))
        checkSurface(room)
        val maps = room["images"].asJsonArray.map { it.asJsonObject["name"].asString }
        assertEquals(4, maps.count { it.startsWith("Contact shadows ") })
    }

    @Test fun bakedShadowsMatchTheRuntimeDisplayLayout() {
        val layout = File(assets, "../../../../design/shop-source/display-bounds.json")
        val baked = JsonParser.parseString(layout.readText()).asJsonArray.associate {
            it.asJsonObject["id"].asString to it.asJsonObject
        }
        val actual = showroomDisplays(products)
        assertEquals(actual.map { it.id }.toSet(), baked.keys)
        for (display in actual) {
            val entry = baked.getValue(display.id)
            val position = entry["position"].asJsonArray
            assertEquals(display.id, display.x, position[0].asFloat, .0001f)
            assertEquals(display.id, display.y, position[1].asFloat, .0001f)
            assertEquals(display.id, display.z, position[2].asFloat, .0001f)
            assertEquals(display.id, display.yaw, entry["yaw"].asFloat, .0001f)
        }
    }

    @Test fun globeInstancesKeepThePrizeMaterialsAtLowerCost() {
        var stock = 0
        for ((kind,pieces) in GlobeMix().pieces.groupBy { it.kind }) {
            val original = header(File(assets,"props/${kind.model}.glb"))
            val small = header(File(assets,"props/globe/${kind.model}.glb"))
            assertEquals(original["materials"],small["materials"])
            stock += pieces.size * triangles(small)
        }
        assertTrue(stock < 60000)
    }

    @Test fun airlinerIsBakedNoseForwardWithNoRootScale() {
        val doc = header(File(assets,"atmosphere/airliner.glb"))
        assertFalse(doc["nodes"].asJsonArray[0].asJsonObject.has("scale"))
        val p = doc["accessors"].asJsonArray[0].asJsonObject
        fun extent(axis: Int) = p["max"].asJsonArray[axis].asFloat-p["min"].asJsonArray[axis].asFloat
        assertTrue(extent(2)/extent(0) in 1.1f..1.35f)
        assertTrue(extent(2)/extent(1) > 4f)
        assertTrue(triangles(doc) < 1000)
    }
}
