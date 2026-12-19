package com.jenn.blindboxworld.content

import android.content.Context
import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import java.io.DataInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.cos
import kotlin.math.sin

internal data class SwimWake(
    var x: Float = 0f,
    var z: Float = 0f,
    var level: Float = Float.NaN,
    var immersion: Float = 0f,
    var moving: Boolean = false,
)

internal fun hasRippleWater(figure: String) =
    figure == "strawberlina" || figure == "bananito" ||
        figure == "niu-lai" ||
        figure == "tralalero-tralala" || figure == "tung-tung-tung" || figure == "secret-capybara-toilet"

/** Transparent highlights reveal the reflection, rocks, plants and fish in the original captures. */
internal suspend fun animateWorldWater(world: Entity, context: Context, figure: String, wake: SwimWake, cattle: ValleyCattle?, eye: () -> Vector3?) = coroutineScope {
    val folder = "worlds/$figure"
    if (figure == "strawberlina" || figure == "bananito") {
        val coast = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            context.assets.open("$folder/coast.bin").buffered().use {
                CoastalWaves(DataInputStream(it), beach = figure == "bananito")
            }
        }
        val ripples = try {
            TextureResource.load("worlds/coastal-ripples.png", com.pico.spatial.core.ecs.LoadType.FROM_ASSETS,
                TextureCreateOption()).also { it.toGlobal() }
        } catch (e: ResourceLoadingException) {
            android.util.Log.w("WorldWater", "Drawing swells without the fine wind texture", e)
            null
        }
        try { animateWaterLayer(world, coast, wake, ripples) } finally { ripples?.close() }
        return@coroutineScope
    }
    val pond = when (figure) {
        "tung-tung-tung" -> "villa" to WaterCapture.VILLA
        "tralalero-tralala" -> "temple" to WaterCapture.TEMPLE
        "secret-capybara-toilet" -> "garden-pond" to WaterCapture.GARDEN
        else -> null
    }
    if (pond != null) {
        val (name, capture) = pond
        val assets = "$folder/$name"
        val field = context.assets.open("$assets/surface.bin").buffered().use {
            ValleyLake(DataInputStream(it), capture, eye)
        }
        val texture = TextureResource.load("$assets/reflection.jpg", com.pico.spatial.core.ecs.LoadType.FROM_ASSETS,
            TextureCreateOption()).also { it.toGlobal() }
        try { animateWaterLayer(world, field, wake, texture, repeatTexture = capture == WaterCapture.TEMPLE) }
        finally { texture.close() }
        return@coroutineScope
    }
    if (figure == "niu-lai") {
        val valley = "$folder/valley"
        suspend fun draw(field: WaterLayer, image: String) {
            val texture = TextureResource.load("$valley/$image", com.pico.spatial.core.ecs.LoadType.FROM_ASSETS,
                TextureCreateOption()).also { it.toGlobal() }
            try { animateWaterLayer(world, field, wake, texture, repeatTexture = true) }
            finally { texture.close() }
        }
        launch {
            val lake = context.assets.open("$valley/lake.bin").buffered().use { ValleyLake(DataInputStream(it), eye = eye) }
            val wind = lake.windLayer()
            launch { cattle?.animate(world, lake) }
            launch { draw(wind, "wind-glints.png") }
            draw(lake, "reflection.png")
        }
        launch {
            val falls = context.assets.open("$valley/waterfall.bin").buffered().use { Waterfall(DataInputStream(it)) }
            draw(falls, "fall-filaments.png")
        }
    } else {
        val shores = context.assets.list(folder).orEmpty().filter { it.startsWith("shoreline") && it.endsWith(".bin") }
        for (name in shores) launch {
            val field = context.assets.open("$folder/$name").buffered().use { PondWaves(DataInputStream(it)) }
            animateWaterLayer(world, field, wake)
        }
    }
    Unit
}

internal interface WaterLayer {
    val positions: FloatArray? get() = null
    val uv: FloatArray? get() = null
    val rgba: ByteArray
    fun shade(seconds: Float, wake: SwimWake)
    fun createMesh(): MeshResource
}

private suspend fun animateWaterLayer(world: Entity, field: WaterLayer, wake: SwimWake, texture: TextureResource? = null, repeatTexture: Boolean = false) {
    val mesh = field.createMesh()
    val material = UnlitMaterial.create(BlendingMode.TRANSPARENT)
    val surface = Entity()
    try {
        mesh.toGlobal()
        material.toGlobal()
        material.setCullingMode(MaterialCullingMode.NONE)
        material.setApplyToneMapping(false)
        material.setDepthWrite(false)
        material.setOpacity(1f)
        material.setBaseColor(Color4.WHITE)
        if (texture != null) material.setBaseColorTextureParameter(MaterialTextureParameter(texture, MaterialTextureSampler().apply {
            val wrap = if (repeatTexture) SamplerWrapMode.REPEAT else SamplerWrapMode.CLAMP_TO_EDGE
            sWrapMode = wrap
            tWrapMode = wrap
        }, 0))
        surface.components.set(TransformComponent())
        surface.components.set(ModelComponent(mesh, material))
        if (!world.valid || !world.addChild(surface)) return
        if (texture != null) android.util.Log.i("WorldWater", "Mounted ${field.javaClass.simpleName} with animated texture")
        val start = withFrameNanos { it }
        var last = start
        while (world.valid && surface.valid) {
            val frame = withFrameNanos { it }
            if (frame - last < 50_000_000L) continue
            // Sample tracking on the main thread. Only numeric wave calculations run off-thread.
            // Await each result before uploading so buffers never race or queue up.
            val snapshot = wake.copy()
            val time = (frame - start) * 1e-9f
            val eye = (field as? ValleyLake)?.sampleEye()
            withContext(Dispatchers.Default) {
                if (field is ValleyLake) field.shadeAt(time, snapshot, eye)
                else field.shade(time, snapshot)
            }
            if (!world.valid || !surface.valid) break
            if (field is ValleyLake) field.publishSurface()
            field.positions?.let { xyz -> mesh.updateRawMeshVertexBuffer(0) { it.asFloatBuffer().put(xyz); true } }
            field.uv?.let { uv -> mesh.updateRawMeshVertexBuffer(2) { it.asFloatBuffer().put(uv); true } }
            mesh.updateRawMeshVertexBuffer(1) { it.put(field.rgba); true }
            last = frame
        }
    } finally {
        surface.releaseScene()
        material.close()
        mesh.close()
    }
}

private class PondWaves(data: DataInputStream) : WaterLayer {
    private val columns = data.readInt()
    private val rows = data.readInt()
    private val x0 = data.readFloat()
    private val z0 = data.readFloat()
    private val spacing = data.readFloat()
    private val level = data.readFloat()
    private val mask = ByteArray(columns * rows).also(data::readFully)
    private val grid = IntArray(mask.size) { -1 }
    private val count = mask.count { (it.toInt() and 255) > 1 }
    private val xyz = FloatArray(count * 3)
    private val edge = FloatArray(count)
    private val sinX = FloatArray(count)
    private val cosX = FloatArray(count)
    private val sinZ = FloatArray(count)
    private val cosZ = FloatArray(count)
    override val rgba = ByteArray(count * 4)
    private val indices: IntArray
    private val bounds: BoundingBox

    init {
        var vertex = 0
        for (i in mask.indices) {
            val opacity = mask[i].toInt() and 255
            if (opacity <= 1) continue
            grid[i] = vertex
            val x = x0 + (i % columns) * spacing
            val z = z0 + (i / columns) * spacing
            xyz[vertex * 3] = x
            xyz[vertex * 3 + 1] = level
            xyz[vertex * 3 + 2] = z
            edge[vertex] = opacity.toFloat()
            val phaseX = x * 19f + sin(z * 9f)
            sinX[vertex] = sin(phaseX)
            cosX[vertex] = cos(phaseX)
            sinZ[vertex] = sin(z * 16f)
            cosZ[vertex] = cos(z * 16f)
            vertex++
        }
        val faces = IntArray(count * 6)
        var n = 0
        for (i in 0 until grid.size - columns - 1) {
            if ((i+1) % columns == 0) continue
            val a = grid[i]
            val b = grid[i+columns]
            val c = grid[i+1]
            val d = grid[i+columns+1]
            if (a < 0 || b < 0 || c < 0 || d < 0) continue
            faces[n++] = a; faces[n++] = b; faces[n++] = c
            faces[n++] = c; faces[n++] = b; faces[n++] = d
        }
        indices = faces.copyOf(n)
        bounds = waterBounds(xyz)
        shade(0f, SwimWake())
    }

    override fun shade(seconds: Float, wake: SwimWake) {
        // Separate the spatial and time phases to evaluate the website's two waves
        // with four trig calls per frame, regardless of the number of pond vertices.
        val sx = sin(seconds * 1.3f); val cx = cos(seconds * 1.3f)
        val sz = sin(seconds * .9f); val cz = cos(seconds * .9f)
        val immersed = wake.immersion > 0f && abs(level - wake.level) < .02f
        val phase = seconds * (if (wake.moving) .85f else .4f)
        for (i in edge.indices) {
            val wave = ((sinX[i] * cx + cosX[i] * sx) * (sinZ[i] * cz - cosZ[i] * sz)).coerceAtLeast(0f)
            val square = wave * wave
            val fourth = square * square
            val shine = fourth * fourth * fourth
            var ring = 0f
            if (immersed) {
                val dx = xyz[i * 3] - wake.x
                val dz = xyz[i * 3 + 2] - wake.z
                val distanceSquared = dx * dx + dz * dz
                if (distanceSquared in .012f..0.37f) {
                    val distance = sqrt(distanceSquared)
                    val age = (distance - .16f) / .4f
                    if (age in 0f..1f) {
                        val cycle = (age - phase) * 3f
                        val line = abs(cycle - kotlin.math.round(cycle))
                        ring = (1f - line * 2.8f).coerceAtLeast(0f) * (1f - age) * wake.immersion
                    }
                }
            }
            val k = i * 4
            rgba[k] = (5 + 95 * shine + 60 * ring).toInt().toByte()
            rgba[k+1] = (32 + 115 * shine + 92 * ring).toInt().toByte()
            rgba[k+2] = (43 + 108 * shine + 92 * ring).toInt().toByte()
            rgba[k+3] = (edge[i] * (.19f + shine * .21f + ring * .34f)).toInt().toByte()
        }
    }

    override fun createMesh() = createWaterMesh(xyz, rgba, indices, bounds)
}

/** Animated streaks aligned to the scanned waterfall in Niu Lai's original world-waterfall.js. */
internal class Waterfall(data: DataInputStream) : WaterLayer {
    private val columns = 65
    private val rows = 73
    private val xyz = FloatArray(columns * rows * 3) { data.readFloat() }
    override val uv = FloatArray(columns * rows * 2)
    private val edge = FloatArray(columns * rows)
    override val rgba = ByteArray(columns * rows * 4)
    private val indices = IntArray((columns - 1) * (rows - 1) * 6)

    init {
        fun smooth(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        var triangle = 0
        for (j in 0 until rows) for (i in 0 until columns) {
            val k = j * columns + i
            val u = i.toFloat() / (columns - 1)
            val v = j.toFloat() / (rows - 1)
            edge[k] = smooth(u/.14f) * smooth((1f-u)/.14f) * smooth(v/.08f) * smooth((1f-v)/.08f)
            if (i + 1 < columns && j + 1 < rows) {
                indices[triangle++] = k; indices[triangle++] = k + 1; indices[triangle++] = k + columns
                indices[triangle++] = k + 1; indices[triangle++] = k + columns + 1; indices[triangle++] = k + columns
            }
            rgba[4*k] = 243.toByte()
            rgba[4*k+1] = 249.toByte()
            rgba[4*k+2] = 255.toByte()
        }
        shade(0f, SwimWake())
    }

    override fun shade(seconds: Float, wake: SwimWake) {
        for (j in 0 until rows) {
            val v = j.toFloat() / (rows - 1)
            val bend = sin(v * 9f + seconds) * 1.1f
            for (i in 0 until columns) {
                val u = i.toFloat() / (columns - 1)
                val k = j * columns + i
                // v increases upstream. Scrolling forward in texture space
                // therefore carries the filaments from the cliff lip to the lake.
                uv[2*k] = u*.84f+.018f*bend+.012f*sin(v*19f+seconds*1.3f)
                uv[2*k+1] = v*2.4f+(seconds*.94f)%1f
                val stream = .55f+.45f*sin(u*37f+bend)
                val churn = (1f-v)*(1f-v)*(.55f+.45f*sin(v*29f+seconds*7f+u*17f))
                rgba[4*k+3] = (edge[k]*(125f+72f*stream+53f*churn)).toInt().toByte()
            }
        }
    }

    override fun createMesh() = createWaterMesh(xyz, rgba, indices, waterBounds(xyz), "Waterfall curtains", uv)
}

internal fun waterBounds(xyz: FloatArray): BoundingBox {
    val min = FloatArray(3) { Float.POSITIVE_INFINITY }
    val max = FloatArray(3) { Float.NEGATIVE_INFINITY }
    for (i in xyz.indices) {
        val axis = i % 3
        min[axis] = minOf(min[axis], xyz[i])
        max[axis] = maxOf(max[axis], xyz[i])
    }
    val low = Vector3(min[0], min[1], min[2])
    val high = Vector3(max[0], max[1], max[2])
    return BoundingBox((low + high) * .5f, (high - low) * .5f + Vector3(.01f, .035f, .01f))
}

internal fun createWaterMesh(xyz: FloatArray, rgba: ByteArray, indices: IntArray, bounds: BoundingBox, name: String = "Water ripples", uv: FloatArray? = null): MeshResource {
    return RawMeshDescriptorBuilder().use { builder ->
        builder.streamLayout(RawMeshStreamLayout(0, 0, 12))
            .streamLayout(RawMeshStreamLayout(1, 0, 4))
        if (uv != null) {
            builder.streamLayout(RawMeshStreamLayout(2, 0, 8))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, false, 0, 2))
        }
        builder.streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 0, 1))
            .vertexCount(xyz.size / 3).indexCount(indices.size).indexType(MeshIndexSizeType.UNSIGNED_INT)
            .isDynamic(true).boundingBox(bounds).addSubMesh(0, indices.size, 0, name).build().use { desc ->
                RawMesh.create(desc).use { raw ->
                    check(raw.populateVertexBuffer(0) { it.asFloatBuffer().put(xyz); true })
                    check(raw.populateVertexBuffer(1) { it.put(rgba); true })
                    if (uv != null) check(raw.populateVertexBuffer(2) { it.asFloatBuffer().put(uv); true })
                    check(raw.populateIndicesBuffer { it.asIntBuffer().put(indices); true })
                    MeshResource.createWithRawMesh(raw, name)
                }
            }
    }
}
