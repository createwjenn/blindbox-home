package com.jenn.blindboxworld.content

import com.pico.spatial.core.math.Vector3
import kotlin.math.exp

/** Metres in the rendered world. The normal 3.2 m offset is applied *after* the glide. */
internal const val WORLD_LEAD = .25f
private const val RESPONSE = 20f // A critically damped step settles to within 2% in 0.29 s.

/** Smooth only the walker's horizontal travel. No eye position, gaze or rig animation enters here. */
internal class WorldGlide {
    private var previous: Vector3? = null
    private var position = Vector3.ZERO
    private var velocity = Vector3.ZERO
    private var following = false

    fun advance(target: Vector3, seconds: Float): Vector3 {
        val last = previous
        previous = target
        if (last == null) {
            position = target
            return target
        }
        if (seconds <= 0f) return position
        val step = target - last
        val distance = (target - position).length()
        var dt = seconds
        if (!following) {
            if (distance <= WORLD_LEAD) return position
            // Start partway through the crossing frame, even on a slower display.
            dt *= ((distance - WORLD_LEAD) / step.length().coerceAtLeast(.00001f)).coerceAtMost(1f)
            following = true
        }
        // Exact critically damped solution for a target moving linearly over this frame.
        // A stationary target decelerates the glide without a spring-back at the end.
        val speed = step * (1f / seconds)
        val offset = position - target + speed * (dt + 2f / RESPONSE)
        val slope = velocity - speed + offset * RESPONSE
        val decay = exp(-RESPONSE * dt)
        position = target - speed * (2f / RESPONSE) + (offset + slope * dt) * decay
        velocity = speed + (velocity - speed - slope * (RESPONSE * dt)) * decay
        if (step.length() == 0f && (position - target).length() < .0005f && velocity.length() < .01f) {
            following = false
            position = target
            velocity = Vector3.ZERO
        }
        return position
    }
}
