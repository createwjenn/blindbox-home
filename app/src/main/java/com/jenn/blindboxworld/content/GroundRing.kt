package com.jenn.blindboxworld.content

/** Latch the last visible ray on pinch-down, before the gesture shifts hand aim. */
internal class GroundHover {
    private var press: GroundPress? = null
    private var updated = 0L
    fun show(value: GroundPress) { press = value; updated = android.os.SystemClock.uptimeMillis() }
    fun current() = press?.takeIf { android.os.SystemClock.uptimeMillis() - updated < 100 }
    fun clear() { press = null }
}
