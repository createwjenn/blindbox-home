package com.jenn.blindboxworld.content

import android.os.SystemClock
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.atan2
import kotlin.math.hypot

/** Render-only floor cue: no collider, input handler, or accessibility action. */
internal class FloorGuide {
    private val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4.WHITE)
        setApplyToneMapping(false)
        setCullingMode(MaterialCullingMode.NONE)
        setDepthWrite(false)
        setOpacity(0f)
    }
    val entity = Entity().apply {
        components.set(TransformComponent())
        val points = listOf(
            Vector3(-0.07f, 0f, 0.26f), Vector3(0.07f, 0f, 0.26f),
            Vector3(0.07f, 0f, -0.05f), Vector3(-0.07f, 0f, -0.05f),
            Vector3(-0.21f, 0f, -0.05f), Vector3(0.21f, 0f, -0.05f),
            Vector3(0f, 0f, -0.31f))
        val mesh = MeshResource.createWithMeshModel(
            MeshModel(points, listOf(0, 1, 2, 0, 2, 3, 4, 5, 6)), null, "onboarding-floor-arrow")
        components.set(ModelComponent(mesh, material))
        enabled = false
    }
    private var shown: String? = null
    private var started = 0L

    fun direction(at: FloorPoint?, yaw: Float) {
        entity.enabled = at != null
        if (at != null) {
            entity.place(at.x,.044f,at.z,.62f,yaw=yaw)
            material.setOpacity(.80f)
        }
    }

    fun update(id: String?, head: Vector3?, target: RoomSpot?, approach: LoftView?, visible: Boolean) {
        if (!visible || id == null || head == null || target == null || approach == null) {
            entity.enabled = false
            shown = null
            return
        }
        if (shown != id) {
            shown = id
            started = SystemClock.uptimeMillis()
        }
        val dx = approach.x - target.x
        val dz = approach.z - target.z
        val length = hypot(dx, dz).coerceAtLeast(0.001f)
        val x = target.x + dx / length * 0.85f
        val z = target.z + dz / length * 0.85f
        val yaw = Math.toDegrees(atan2(-(target.x - x), -(target.z - z)).toDouble()).toFloat()
        entity.place(x, 0.038f, z, yaw = yaw)
        val t = ((SystemClock.uptimeMillis() - started) / 1400f).coerceIn(0f, 1f)
        material.setOpacity(0.3f * t * t * (3f - 2f * t))
        entity.enabled = true
    }
}
