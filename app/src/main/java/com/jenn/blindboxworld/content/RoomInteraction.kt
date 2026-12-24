package com.jenn.blindboxworld.content

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.jenn.blindboxworld.R
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.core.math.Vector3
import kotlin.math.*

internal const val MENU_CLOSE_SIZE = 64
internal const val MENU_CLOSE_GAP = 12

@Composable
internal fun RoomMenuClose(close: () -> Unit) {
    Button(onClick=close, shape=CircleShape, contentPadding=PaddingValues(0.dp),
        modifier=Modifier.padding(bottom=MENU_CLOSE_GAP.dp).size(MENU_CLOSE_SIZE.dp).spatialHoverEffect()
            .semantics { contentDescription = "Close menu" }) { Image(painterResource(R.drawable.room_close), null, Modifier.size(28.dp)) }
}

@Composable
internal fun TravelCurtain() {
    // Black is the transition mask, not an app content surface. The room stays opaque.
    Canvas(Modifier.size(1024.dp)) { drawRect(Color.Black) }
}

/** Prefer a few steps directly away; shorten or turn the retreat if furniture blocks it. */
internal fun roomRetreat(from: FloorPoint, away: FloorPoint): FloorPoint? {
    val length=hypot(away.x,away.z).coerceAtLeast(.001f)
    for (distance in listOf(1.2f,.9f,.6f,.3f)) for (degrees in listOf(0f,30f,-30f,60f,-60f,90f,-90f,180f)) {
        val a=Math.toRadians(degrees.toDouble());val c=cos(a).toFloat();val s=sin(a).toFloat()
        val candidate=FloorPoint(from.x+(away.x*c-away.z*s)/length*distance,
            from.z+(away.x*s+away.z*c)/length*distance)
        if (RoomFloor.isWalkable(candidate) && RoomFloor.route(from,candidate).isNotEmpty()) return candidate
    }
    return null
}

/** Rendered bounds in the furniture holder's local axes, before its saved room rotation. */
internal data class DecorBounds(val center: RoomSpot, val half: RoomSpot) {
    fun nearby(eye: RoomSpot, pose: DecorPose, rotation: Float): Boolean {
        val (x,z) = rotY(eye.x-pose.at.x, eye.z-pose.at.z, -rotation)
        val dx = (abs(x-center.x)-half.x).coerceAtLeast(0f)
        val dy = (abs(eye.y-pose.at.y-center.y)-half.y).coerceAtLeast(0f)
        val dz = (abs(z-center.z)-half.z).coerceAtLeast(0f)
        return dx*dx + dy*dy + dz*dz <= 2.4f*2.4f
    }

    fun viewingSpot(eye: RoomSpot, pose: DecorPose, rotation: Float, wall: Boolean,
                    visibleFrom: (FloorPoint, RoomSpot) -> Boolean): LoftView? {
        val (cx,cz) = rotY(center.x, center.z, rotation)
        val at = RoomSpot(pose.at.x+cx, pose.at.y+center.y, pose.at.z+cz)
        val from = FloorPoint(eye.x,eye.z)
        val facing = if (wall) pose.yaw else Math.toDegrees(atan2(eye.x-at.x, eye.z-at.z).toDouble()).toFloat()
        val offsets = if (wall) listOf(0f, 15f, -15f, 30f, -30f, 45f, -45f)
            else listOf(0f, 20f, -20f, 45f, -45f, 70f, -70f, 95f, -95f, 135f, -135f, 180f)
        for (setback in if (wall) listOf(0f,.30f,.60f) else listOf(0f)) for (offset in offsets) {
            val yaw = facing+offset
            val (s,c) = rotY(0f,1f,yaw-rotation)
            val width = abs(c)*half.x+abs(s)*half.z
            val depth = abs(s)*half.x+abs(c)*half.z
            // Fit both edges and the top/bottom inside a comfortable central viewing angle.
            val fit = depth+maxOf(1.12f, (width+.46f)*1.28f, (abs(eye.y-at.y)+half.y)*1.55f)
            val radius = if (wall) maxOf(fit, ART_VIEW_DISTANCE) + setback else fit
            val (dx,dz) = rotY(0f,radius,yaw)
            val to = FloorPoint(at.x+dx,at.z+dz)
            if (RoomFloor.isWalkable(to) && visibleFrom(to,at) &&
                (from.distanceTo(to)<.015f || RoomFloor.route(from,to).isNotEmpty()))
                return LoftView(to.x,eye.y,to.z,yaw)
        }
        return null
    }
}

/** Find a clear, level view of the selected frame. Fade travel needs a safe landing,
 * even when a path from the previous view would run through the item being moved. */
internal fun placementView(item: Furnishing, pose: DecorPose, eye: RoomSpot,
                           blockers: List<HudOccluder>): LoftView? {
    val box = placementVolume(item, pose)
    val center = Vector3(box.x, box.y, box.z)
    val facing = if (item.wall) pose.yaw else
        Math.toDegrees(atan2(eye.x-box.x, eye.z-box.z).toDouble()).toFloat()
    var best: LoftView? = null
    var bestScore = Float.POSITIVE_INFINITY
    // Keep the full frame between the rotate button and the option card when space permits.
    for (i in 0..(if (item.wall) 6 else 24)) {
        val offset = (if (i % 2 == 0) -1 else 1) * ((i+1)/2) * 15f
        val yaw = facing + offset
        val (s,c) = rotY(0f,1f,yaw-pose.yaw)
        val width = (abs(c)*pose.wallWidth(item) + abs(s)*item.depth)/2
        val depth = (abs(s)*pose.wallWidth(item) + abs(c)*item.depth)/2
        val fit = depth + maxOf(if (item.wall) 2.45f else 1.7f, (width*6.1f).coerceAtMost(5.5f), (abs(eye.y-box.y)+box.h)*1.95f)
        for (delta in listOf(0f,.45f,-.40f,.90f,-.85f,-1.35f,-1.90f,-2.50f,-3.20f,-4f)) {
            val distance = fit+delta
            if (distance < depth+1.05f) continue
            val (dx,dz) = rotY(0f,distance,yaw)
            val at = FloorPoint(box.x+dx,box.z+dz)
            if (!RoomFloor.isWalkable(at)) continue
            val origin = Vector3(at.x,eye.y,at.z)
            // Allow a backing wall, a support or a rug at the very end of the ray.
            val clear = blockers.minOfOrNull { it.entry(origin,center,0f) } ?: 1f
            if (clear < .03f) continue
            val score = abs(offset)/180f + abs(delta)*(if (delta<0) 1.2f else .35f) +
                (if (clear < .94f) 10f*(1f-clear)+4f else 0f)
            if (score < bestScore) {
                best = LoftView(at.x,eye.y,at.z,yaw)
                if (score == 0f) return best
                bestScore = score
            }
        }
    }
    return best
}

private const val ART_VIEW_DISTANCE = 2.5f
internal const val ART_PICKER_WIDTH = 1.10f
internal data class ArtPickerPlacement(val view: LoftView, val width: Float)

/** Pick a stationary, room-space position. Test the cone occupied by the whole card,
 * including its close button, so an oblique wall or shelf cannot slice off a column. */
internal fun artPickerPlacement(eye: RoomSpot, frame: DecorPose, blockers: List<HudOccluder>): ArtPickerPlacement =
    collectionPlacement(eye, frame, blockers, 1.65f, ART_PICKER_WIDTH, preferFullWidth = true)

internal fun collectionPlacement(eye: RoomSpot, frame: DecorPose, blockers: List<HudOccluder>,
                                 distance: Float, width: Float, preferFullWidth: Boolean = false): ArtPickerPlacement {
    val origin = Vector3(eye.x, eye.y, eye.z)
    val dx = eye.x - frame.at.x
    val dz = eye.z - frame.at.z
    val facing = if (hypot(dx, dz) > .01f) Math.toDegrees(atan2(dx, dz).toDouble()).toFloat() else frame.yaw
    var best: ArtPickerPlacement? = null
    for (angle in listOf(0f, 20f, -20f, 40f, -40f, 65f, -65f, 90f, -90f, 115f, -115f, 140f, -140f, 180f)) {
        val yaw = facing + angle
        val (x, z) = rotY(0f, -distance, yaw)
        val end = Vector3(eye.x+x, eye.y-.09f, eye.z+z)
        val limit = blockers.minOfOrNull { it.entry(origin, end, width * .66f) } ?: 1f
        val scale = if (limit >= 1f) 1f else (limit*.94f).coerceAtLeast(.03f)
        val candidate = ArtPickerPlacement(LoftView(eye.x+x*scale, eye.y-.09f*scale, eye.z+z*scale, yaw),
            width*scale)
        // Keep the panel beside the selected object when a slightly closer fit is enough.
        if (scale == 1f || (!preferFullWidth && angle == 0f && scale >= .72f)) return candidate
        if (best == null || candidate.width > best.width) best = candidate
    }
    return requireNotNull(best)
}

internal const val DECOR_MENU_WIDTH = .48f

/** Project the four footprint corners from the arrival viewpoint, then clear the
 * outermost edge by the full angular half-width of the viewer-facing card. */
internal fun decorMenuView(eye: RoomSpot, center: RoomSpot, half: RoomSpot, rotation: Float): LoftView {
    val dx = center.x - eye.x
    val dz = center.z - eye.z
    val distance = hypot(dx, dz).coerceAtLeast(.001f)
    val forwardX = dx / distance
    val forwardZ = dz / distance
    val radius = (distance * .68f).coerceIn(.55f, 1.35f)
    var left = 0f
    var right = 0f
    var top = Float.NEGATIVE_INFINITY
    for (x in listOf(-half.x, half.x)) for (z in listOf(-half.z, half.z)) {
        val (ox, oz) = rotY(x, z, rotation)
        val depth = (distance + ox * forwardX + oz * forwardZ).coerceAtLeast(.01f)
        val angle = atan2(-ox * forwardZ + oz * forwardX, depth)
        left = minOf(left, angle)
        right = maxOf(right, angle)
        top = maxOf(top, (center.y + half.y - eye.y) / depth)
    }
    val margin = atan2(DECOR_MENU_WIDTH / 2, radius) + .055f
    val candidates = listOf(right + margin, left - margin)
    val angle = candidates.sortedBy { abs(it) }.firstOrNull {
        val x = eye.x + radius * (forwardX * cos(it) - forwardZ * sin(it))
        val z = eye.z + radius * (forwardZ * cos(it) + forwardX * sin(it))
        abs(x) < 4.1f && abs(z) < 4.2f
    } ?: candidates.minBy { abs(it) }
    // A very wide, close piece can occupy both sides of the field of view.
    // Keep the controls visible in the clear space above it in that case.
    val above = abs(angle) + atan2(DECOR_MENU_WIDTH / 2, radius) > .64f && top < .3f
    val bearing = if (above) angle.coerceIn(-.36f,.36f) else angle
    val x = eye.x + radius * (forwardX * cos(bearing) - forwardZ * sin(bearing))
    val z = eye.z + radius * (forwardZ * cos(bearing) + forwardX * sin(bearing))
    val defaultY = eye.y + ((center.y - eye.y) * .35f).coerceIn(-.22f,.18f)
    val y = if (above) maxOf(defaultY, eye.y + radius * top + .32f) else defaultY
    val yaw = Math.toDegrees(atan2(eye.x-x,eye.z-z).toDouble()).toFloat()
    return LoftView(x,y,z,yaw)
}


internal const val ROTATION_BUTTON_DP = 80
internal const val ROTATION_BUTTON_METRES = .225f

@Composable
internal fun FurnitureRotationButton(onClick: () -> Unit) {
    Button(onClick=onClick, shape=CircleShape, contentPadding=PaddingValues(0.dp),
        modifier=Modifier.size(ROTATION_BUTTON_DP.dp).spatialHoverEffect()
            .semantics { contentDescription = "Rotate furniture left 90 degrees" }) {
        Canvas(Modifier.size(44.dp)) {
            val w = size.width
            val stroke = w * .092f
            val tip = Offset(.15f*w,.41f*w)
            drawArc(Color.White, 145f, -305f, false, Offset(.15f*w,.15f*w),
                androidx.compose.ui.geometry.Size(.70f*w,.70f*w),
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round))
            drawLine(Color.White, Offset(.105f*w,.14f*w), tip, stroke, StrokeCap.Round)
            drawLine(Color.White, Offset(.42f*w,.37f*w), tip, stroke, StrokeCap.Round)
        }
    }
}
