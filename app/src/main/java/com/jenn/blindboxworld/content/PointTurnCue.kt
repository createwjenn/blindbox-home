package com.jenn.blindboxworld.content

import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private data class CueDot(val x: Float, val y: Float, val radius: Float)

/** Two meshes for the complete cue. Vertex alpha softens each dot into the scene. */
private class DotStrip(parent: Entity, name: String, dots: List<CueDot>, warmth: Float) {
    private val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4.WHITE)
        setApplyToneMapping(false)
        setDepthTest(false)
        setDepthWrite(false)
        setCullingMode(MaterialCullingMode.NONE)
    }
    private val mesh: MeshResource
    private val entity = Entity().apply { components.set(TransformComponent()); enabled = false }
    private var opacity = 0f

    init {
        val points = mutableListOf<Vector3>()
        val colors = mutableListOf<Color4>()
        val triangles = mutableListOf<Int>()
        val segments = 20
        val radii = listOf(.60f, .88f, 1.04f, 1.36f)
        val alpha = listOf(1f, .87f, .36f, 0f)
        for (dot in dots) {
            val center = points.size
            points += Vector3(dot.x, dot.y, 0f)
            colors += Color4(1f, .98f, warmth, 1f)
            for (ring in radii.indices) {
                val first = points.size
                for (i in 0 until segments) {
                    val a = i * 2.0 * PI / segments
                    val r = radii[ring] * dot.radius
                    points += Vector3(dot.x + cos(a).toFloat()*r, dot.y + sin(a).toFloat()*r, 0f)
                    colors += Color4(1f, .98f, warmth, alpha[ring])
                    val v = first + i
                    val w = first + (i+1) % segments
                    if (ring == 0) triangles.addAll(listOf(center, v, w))
                    else triangles.addAll(listOf(v-segments, v, w, v-segments, w, w-segments))
                }
            }
        }
        mesh = MeshResource.createWithMeshModel(MeshModel(points, triangles, colors = colors), null, name)
        entity.components.set(ModelComponent(mesh, material))
        parent.addChild(entity)
    }

    fun update(side: Int, travel: Float, alpha: Float) {
        if (alpha <= 0f && opacity <= 0f) return
        if (alpha > 0f) entity.place(side*(.215f + travel), -.065f, -.94f, roll = if (side < 0) 180f else 0f)
        if (alpha != opacity) {
            material.setOpacity(alpha)
            entity.enabled = alpha > 0f
            opacity = alpha
        }
    }

    fun close() {
        if (entity.valid) entity.releaseScene()
        mesh.close()
        material.close()
    }
}

internal class PointTurnCue(parent: Entity) {
    private val chevron = DotStrip(parent, "turn-chevron", (-3..3).map { i ->
        CueDot(.045f - abs(i)*.015f, i*.015f, if (i == 0) .0095f else .0072f)
    }, warmth = .85f)
    private val trail = DotStrip(parent, "turn-trail", (0..3).map { i ->
        CueDot(.046f - i*.027f, 0f, .0059f - i*.00055f)
    }, warmth = 1f)
    private var side = 0
    private var released = true
    private var held = 0f
    private var visibility = 0f

    fun update(direction: Int, dt: Float) {
        if (direction == 0 && visibility == 0f) return
        if (direction != 0 && (direction != side || released)) {
            side = direction
            held = 0f
            visibility = 0f
        }
        released = direction == 0
        if (direction != 0 && held >= 1.15f && visibility == 1f) return
        visibility = if (direction == 0) (visibility - dt/.12f).coerceAtLeast(0f)
            else (visibility + dt/.10f).coerceAtMost(1f)
        if (direction != 0) held = (held + dt).coerceAtMost(1.15f)
        // As the held point engages rotation, send one outward pulse and settle back to the chevron.
        val phase = ((held - POINT_TURN_HOLD_MS/1000f)/.80f).coerceIn(0f, 1f)
        val pulse = (sin(PI * phase).toFloat()).coerceIn(0f, 1f)
        chevron.update(side, 0f, visibility * (1f - .84f*pulse))
        trail.update(side, .082f*phase, visibility*pulse)

    }

    fun close() { trail.close(); chevron.close() }
}
