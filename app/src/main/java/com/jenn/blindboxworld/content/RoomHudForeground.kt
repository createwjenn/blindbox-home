package com.jenn.blindboxworld.content

import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.PointLightComponent
import com.pico.spatial.core.ecs.SortAsUIElementComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Distance along the cone from the eye to the four corners of an attachment. */
internal class HudOccluder(val x: Float, val y: Float, val z: Float, val w: Float, val h: Float, val d: Float) {
    fun entry(eye: Vector3, end: Vector3, halfDiagonal: Float): Float {
        var near = 0f
        var far = 1f
        fun clip(distance: Float, speed: Float): Boolean {
            if (abs(speed) < .00001f) return distance <= 0f
            val t = distance / speed
            if (speed > 0f) near = maxOf(near, t) else far = minOf(far, t)
            return near <= far
        }
        fun axis(origin: Float, destination: Float, center: Float, half: Float): Boolean {
            val delta = destination - origin
            return clip(center-half-origin, delta+halfDiagonal) && clip(origin-center-half, halfDiagonal-delta)
        }
        return if (axis(eye.x,end.x,x,w) && axis(eye.y,end.y,y,h) && axis(eye.z,end.z,z,d)) near else 1f
    }
}

internal fun roomHudOccluders(furnishing: RoomFurnishing, placed: Collection<RoomSpot>): List<HudOccluder> = buildList {
    // The loft walls, floor and ceiling also intercept rays, especially when turning beside a window.
    for (x in listOf(-4.26f,4.26f)) add(HudOccluder(x,2f,0f,.045f,2.25f,4.55f))
    for (z in listOf(-4.46f,4.46f)) add(HudOccluder(0f,2f,z,4.40f,2.25f,.045f))
    add(HudOccluder(0f,-.05f,0f,4.40f,.05f,4.55f))
    add(HudOccluder(0f,4.12f,0f,4.40f,.06f,4.55f))
    for (id in furnishing.placedIds) {
        val piece = furnishing.pieces.getValue(id)
        val pose = furnishing.visualPose(id)
        val p = pose.at
        val radians = Math.toRadians(pose.yaw.toDouble())
        val c = abs(cos(radians)).toFloat()
        val s = abs(sin(radians)).toFloat()
        val hh = piece.height * .5f
        add(HudOccluder(p.x, p.y + if (piece.wall) 0f else hh, p.z,
            (c*piece.width + s*piece.depth)*.5f, hh, (s*piece.width + c*piece.depth)*.5f))
    }
    for (p in placed) add(HudOccluder(p.x,p.y+.13f,p.z,.13f,.13f,.13f))
}

/** The foreground and original head anchors have the same pose. Scaling from the eye
 * preserves the angular size and location of both the pixels and native hit surface. */
internal class RoomHudForeground(private val head: Entity, private val room: Entity) {
    val layer = Entity().apply { components.set(TransformComponent()); head.addChild(this) }
    // One stationary origin shared by the native card, its pick surface and its 3D previews.
    val collectionAnchor = Entity().apply { components.set(TransformComponent()); room.addChild(this) }
    private var lastScale = 1f
    private var lastCheck = 0L
    private val previewLights = mutableMapOf<Entity, Float>()
    private var previewScale = 1f

    private val stillness = HudStillness()
    private var motionTime = 0L

    /** Fade the walking controls during navigation, never just because the player looks around. */
    fun quietHud(frame: Long, pads: Entity?, padsAllowed: Boolean, interacting: Boolean, navigating: Boolean = false) {
        if (pads == null || (motionTime != 0L && frame-motionTime < 80_000_000L)) return
        val dt = if (motionTime == 0L) .08f else ((frame-motionTime)*1e-9f).coerceAtMost(.25f)
        motionTime = frame
        val alpha = stillness.advance(dt, navigating, interacting)
        pads.setOpacity(alpha)
        pads.enabled = padsAllowed && alpha > .01f
    }

    fun anchorCollection(eye: RoomSpot, source: DecorPose, distance: Float, width: Float,
                         blockers: List<HudOccluder>) {
        val placement = collectionPlacement(eye, source, blockers, distance, width)
        previewScale = placement.width / width
        val view = placement.view
        val (dx, dz) = rotY(0f, distance * previewScale, view.heading)
        collectionAnchor.place(view.x + dx, view.y, view.z + dz, previewScale, yaw = view.heading)
        for ((lamp, intensity) in previewLights) if (lamp.valid) setPreviewLight(lamp, intensity)
    }

    private fun setPreviewLight(lamp: Entity, nominal: Float) {
        lamp.components[PointLightComponent::class.java]?.intensity = nominal * previewScale * previewScale
    }

    fun addPreviewLight(entity: Entity, nominal: Float) {
        previewLights[entity] = nominal
        setPreviewLight(entity, nominal)
    }

    fun removePreviewLight(entity: Entity) { previewLights.remove(entity) }

    fun sortPreview(model: Entity) {
        if (model.components[ModelComponent::class.java] != null) {
            model.components.set(SortAsUIElementComponent(distanceBias = .035f))
        }
        model.getChildren().forEach(::sortPreview)
    }

    fun update(frame: Long, blockers: List<HudOccluder>, pads: Entity?) {
        if (frame - lastCheck < 24_000_000L || pads?.enabled != true) return
        lastCheck = frame
        val eye = head.convertPositionTo(Vector3(0f,0f,0f), room)
        val end = head.convertPositionTo(pads.pos(), room)
        var scale = 1f
        for (bounds in blockers) {
            val distance = bounds.entry(eye,end,.24f)
            if (distance < 1f) scale = min(scale,(distance * .92f).coerceAtLeast(.055f))
        }
        if (abs(lastScale-scale) < .003f) return
        layer.components[TransformComponent::class.java]?.setScaleVector(Vector3(scale,scale,scale))
        lastScale = scale
    }
}
