package com.jenn.blindboxworld.content

import kotlin.math.abs
import kotlin.math.hypot

/** Built into the entrance wall beside the dining table. */
internal object CornerShop {
    val at = RoomSpot(3.11f, 0f, 4.39f)
    const val yaw = 180f

    // Include the close circle and its gap in the height below the 0.95 m sill.
    const val menuWidthDp = 320
    const val menuWidth = .72f
    const val menuHeight = menuWidth * (MENU_CLOSE_SIZE + MENU_CLOSE_GAP + 44 + 52) / menuWidthDp
    const val menuCenterY = .90f - menuHeight / 2

    // Frame the plaque, window and full menu without changing head pitch.
    const val approachDistance = 3.0f
    fun near(x: Float, z: Float) = hypot(x - at.x, z - at.z) <= approachDistance + .25f

    fun canEnter(arrival: FloorPoint?, eye: FloorPoint, forwardX: Float, forwardZ: Float): Boolean {
        if (arrival == null || arrival.distanceTo(eye) > .45f) return false
        val dx = at.x - eye.x
        val dz = at.z - eye.z
        return dx*forwardX + dz*forwardZ > .75f * hypot(dx,dz) * hypot(forwardX,forwardZ)
    }

    fun coversDisplay(x: Float, centerY: Float, width: Float, height: Float) =
        abs(x - at.x) < .83f + width / 2 && centerY + height / 2 > .95f && centerY - height / 2 < 2.26f
}
