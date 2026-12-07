package com.jenn.blindboxworld.content

import com.pico.spatial.core.math.Vector3
import kotlin.math.*

internal data class FurnitureControl(val view: LoftView, val scale: Float)

private data class Cone(val x: Float, val y: Float, val z: Float, val angle: Float) {
    fun intersects(other: Cone) = x*other.x + y*other.y + z*other.z >= cos(angle + other.angle)
}

/** Allocate patches of the viewer's sky, so controls at different depths cannot cover each other. */
internal class FurnitureControlLayout(private val eye: RoomSpot, private val blockers: List<HudOccluder>) {
    private val origin = Vector3(eye.x, eye.y, eye.z)
    private val reserved = mutableListOf<Cone>()

    private fun candidate(yaw: Float, elevation: Float, distance: Float, radius: Float,
                          spots: List<HudOccluder>): FurnitureControl? {
        val horizontal = cos(elevation)
        val (x,z) = rotY(0f,-horizontal,yaw)
        val y = sin(elevation)
        val ray = Vector3(x,y,z)
        val end = origin + ray * distance
        if (spots.isNotEmpty() && spots.any { it.entry(origin,origin+ray*16f,16f*radius/distance) < 1f }) return null
        val hit = blockers.minOfOrNull { it.entry(origin,end,radius) } ?: 1f
        val scale = if (hit < 1f) hit*.92f else 1f
        if (distance*scale < .53f) return null
        // Cover both eyes, small tracked movements between updates, and the panel corners.
        val cone = Cone(x,y,z,asin(((radius + .06f/scale)/distance).coerceAtMost(.99f)))
        if (reserved.any { it.intersects(cone) }) return null
        reserved += cone
        val center = origin + ray * (distance*scale)
        return FurnitureControl(LoftView(center.x,center.y,center.z,yaw),scale)
    }

    fun spot(anchor: RoomSpot, radius: Float): FurnitureControl? {
        val dx = eye.x-anchor.x
        val dz = eye.z-anchor.z
        val horizontal = hypot(dx,dz)
        val yaw = Math.toDegrees(atan2(dx,dz).toDouble()).toFloat()
        val pitch = atan2(anchor.y-eye.y,horizontal)
        val distance = hypot(horizontal,anchor.y-eye.y).coerceAtLeast(.85f)
        // Try the actual anchor first, then the nearest free patch above or beside it.
        candidate(yaw,pitch,distance,radius,emptyList())?.let { return it }
        for (ring in 1..12) {
            val step = ring*.155f
            for ((across, rise) in directions) {
                val elevation = (pitch+rise*step).coerceIn(-1.2f,1.2f)
                val turn = Math.toDegrees((across*step/cos(elevation).coerceAtLeast(.35f)).toDouble()).toFloat()
                candidate(yaw+turn,elevation,distance,radius,emptyList())?.let { return it }
            }
        }
        return null
    }

    fun menu(heading: Float, radius: Float, spots: List<HudOccluder>): FurnitureControl? {
        // From inside a potential spot every ray starts in its volume. Reserve its
        // twelve visible outline edges instead, so the cancel card still has a home.
        val silhouettes = spots.flatMap { box ->
            if (abs(eye.x-box.x)>box.w || abs(eye.y-box.y)>box.h || abs(eye.z-box.z)>box.d) listOf(box)
            else buildList {
                for (i in listOf(-1,1)) for (j in listOf(-1,1)) {
                    add(HudOccluder(box.x,box.y+i*box.h,box.z+j*box.d,box.w,.014f,.014f))
                    add(HudOccluder(box.x+i*box.w,box.y,box.z+j*box.d,.014f,box.h,.014f))
                    add(HudOccluder(box.x+i*box.w,box.y+j*box.h,box.z,.014f,.014f,box.d))
                }
            }
        }
        for (turn in listOf(-25f,25f,-40f,40f,-60f,60f,-85f,85f,-115f,115f,-150f,150f,180f)) {
            for (pitch in listOf(-.14f,.16f,.42f,-.42f,.68f,-.68f,1f)) {
                candidate(heading+turn,pitch,1.65f,radius,silhouettes)?.let { return it }
            }
        }
        return null
    }

    companion object {
        private val directions = listOf(0f to 1f, -1f to 0f, 1f to 0f, 0f to -1f,
            -.707f to .707f, .707f to .707f, -.707f to -.707f, .707f to -.707f)
    }
}

/** The space enclosed by each outline, including after a quarter turn. */
internal fun placementVolume(item: Furnishing, pose: DecorPose): HudOccluder {
    val a = Math.toRadians(pose.yaw.toDouble())
    val c = abs(cos(a)).toFloat()
    val s = abs(sin(a)).toFloat()
    val width = pose.wallWidth(item)
    val height = pose.wallHeight(item)
    return HudOccluder(pose.at.x,pose.at.y + (if (item.wall) 0f else height/2) + .008f,pose.at.z,
        (c*width+s*item.depth)/2+.02f,height/2+.02f,(s*width+c*item.depth)/2+.02f)
}
