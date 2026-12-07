package com.jenn.blindboxworld.content

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.ecs.simulation.CollisionCastHitMode
import com.pico.spatial.core.ecs.simulation.CollisionGroup
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDPose
import kotlin.math.*

/** Passive eye-only target. Never changes selection and never intercepts a ray. */
internal class GazeTarget(private val root: Entity) {
    private val entity = Entity().apply {
        components.set(TransformComponent())
        val vertices = mutableListOf<Vector3>()
        val colors = mutableListOf<Color4>()
        val triangles = mutableListOf<Int>()
        val radii = listOf(0f, .003f, .003f, .039f)
        for (i in 0..48) {
            val a = i * 2.0 * PI / 48
            for (j in radii.indices) {
                vertices += Vector3((cos(a)*radii[j]).toFloat(), (sin(a)*radii[j]).toFloat(), 0f)
                colors += Color4(1f, 1f, 1f, if (j < 2) 1f else .3f)
                if (i < 48 && (j == 0 || j == 2)) {
                    val v = i*4+j
                    triangles.addAll(listOf(v, v+4, v+5, v, v+5, v+1))
                }
            }
        }
        val mesh = MeshResource.createWithMeshModel(MeshModel(vertices, triangles, colors = colors), null, "eye-target")
        val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(Color4.WHITE); setApplyToneMapping(false)
            setCullingMode(MaterialCullingMode.NONE); setDepthWrite(false)
        }
        components.set(ModelComponent(mesh, material))
        root.addChild(this)
        enabled = false
    }

    private var filtered: Vector3? = null
    private var lastSample = 0L
    private var reportedVisible = false

    private fun reportFirstVisible() {
        if (reportedVisible) return
        reportedVisible = true
        Log.i("BlindboxGaze", "Eye pose received and target enabled")
    }

    fun dispose() { if (entity.valid) entity.releaseScene() }

    /** Return the rendered ground contact in the same coordinate space used by navigation. */
    fun update(ray: Pair<Vector3, Vector3>?, head: HMDPose?, roomFloor: Boolean, visible: Boolean,
               walkSurface: Entity? = null, destination: WorldDestination? = null): GroundPress? {
        if (!visible || ray == null || head == null) {
            entity.enabled = false
            destination?.hideCursor()
            filtered = null
            return null
        }
        val (eye, raw) = ray
        val now = System.nanoTime()
        val dt = (now-lastSample)*1e-9f
        val old = filtered
        val direction = if (old == null || dt !in 0f.. .12f) raw else {
            val offset = raw-old
            val error = offset.length()
            val rate = if (error > .14f) 32f else 10f
            if (error < .0035f) old else (old+offset*(1f-exp(-rate*dt))).normalize()
        }
        filtered = direction
        lastSample = now
        val hit = root.scene?.rayCast(eye, direction, 30f, CollisionCastHitMode.NEAREST,
            CollisionGroup(CollisionGroup.COLLISION_GROUP_ALL))?.results?.firstOrNull()
        val localEye = root.convertPositionFrom(eye, null)
        val localEnd = root.convertPositionFrom(eye + direction, null)
        val d = localEnd - localEye
        var point = hit?.position?.let { root.convertPositionFrom(it, null) }
        if (point == null && roomFloor && d.y < -.001f) {
            val t = (.025f - localEye.y) / d.y
            if (t in 0f..20f) point = localEye + d * t
        }
        // Keep feedback on the eye ray over open scenery without creating a walk target.
        val at = point ?: (localEye + d * 2f)
        val delta = at - localEye
        val distance = sqrt(delta.x*delta.x + delta.y*delta.y + delta.z*delta.z)
        if (distance < .05f) { entity.enabled=false; destination?.hideCursor(); return null }
        val ground = point != null && ((roomFloor && at.y < .08f) || hit?.entity?.tagged("walkSurface") != null)
        val size = (distance / 2f).coerceIn(.5f, 2.5f)
        if (destination != null && walkSurface != null && hit?.entity?.tagged("walkSurface") != null) {
            entity.enabled = false
            val contact = GroundPress(walkSurface.convertPositionFrom(eye, null),
                walkSurface.convertPositionFrom(hit.position, null), hit.entity.tagged("walkSurfaceMargin") != null)
            return contact.takeIf { destination.showCursor(it, .039f * size) }
                ?.also { reportFirstVisible() }
        }
        destination?.hideCursor()
        if (destination != null && point == null) { entity.enabled = false; return null }
        if (ground) entity.place(at.x, at.y + .012f, at.z, size, pitch = -90f)
        else {
            val p = at - delta * (.012f / distance)
            entity.place(p.x, p.y, p.z, size)
            entity.components[TransformComponent::class.java]?.setQuaternion(root.convertRotationFrom(head.rotation, null))
        }
        entity.enabled = true
        reportFirstVisible()
        if (!ground) return null
        if (roomFloor) return GroundPress(localEye, at)
        val surface = walkSurface ?: return null
        val worldHit = hit ?: return null
        return GroundPress(surface.convertPositionFrom(eye, null),
            surface.convertPositionFrom(worldHit.position, null), worldHit.entity.tagged("walkSurfaceMargin") != null)
    }
}
