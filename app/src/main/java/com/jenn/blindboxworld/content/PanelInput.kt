package com.jenn.blindboxworld.content

import android.os.SystemClock
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/** Panels and the scene have separate input windows. One pinch can arrive in both. */
internal class PanelInput {
    private val pressed = mutableSetOf<String>()
    private var blockedUntil = 0L
    val held get() = pressed.isNotEmpty()

    fun press(id: String, down: Boolean, now: Long) {
        if (down) pressed.add(id)
        else if (pressed.remove(id)) blockedUntil = now + 160
    }

    fun blocked(now: Long) = held || now < blockedUntil

    fun claimTap(now: Long): Boolean {
        if (blocked(now)) return false
        // The scene recognizer and the floor attachment may report the same release.
        blockedUntil = now + 90
        return true
    }
}

internal fun Modifier.trackPanelPress(input: PanelInput, id: String) = pointerInput(input, id) {
    try {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                input.press(id, event.changes.any { it.pressed }, SystemClock.uptimeMillis())
            }
        }
    } finally {
        input.press(id, false, SystemClock.uptimeMillis())
    }
}
