package com.jenn.blindboxworld.content

import android.os.SystemClock
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

/** The window wall is at x=1.56 in survey coordinates. The flight stays over the lawn. */
internal suspend fun flyOverFoyerLawn(world: Entity) {
    val flock = Entity().apply { components.set(TransformComponent()) }
    world.addChild(flock)
    try {
        val birds = List(3) { i ->
            val body = Entity.loadSuspend("asset://worlds/ballerina-capuccina/foyer/swallow-body.glb")
            val left = Entity.loadSuspend("asset://worlds/ballerina-capuccina/foyer/swallow-left.glb")
            val right = Entity.loadSuspend("asset://worlds/ballerina-capuccina/foyer/swallow-right.glb")
            body.addChild(left)
            body.addChild(right)
            body.enabled = false
            body.setName("lawnSwallow$i")
            flock.addChild(body)
            Triple(body,left,right)
        }
        val start = SystemClock.elapsedRealtime()
        while (true) {
            val t = (SystemClock.elapsedRealtime() - start) * .001f
            birds.forEachIndexed { i, (body,left,right) ->
                val phase = (t + 2f - i*.68f) % 19f
                val reverse = ((t + 2f - i*.68f)/19f).toInt() % 2 != 0
                val active = phase < 11f
                if (body.enabled != active) body.enabled = active
                if (active) {
                    val z = if (reverse) 4.6f-phase*1.13f else -7.8f+phase*1.13f
                    val beat = sin(t*(15.6f + i*.8f) + i)
                    val wave = phase*.89f+i*.65f
                    body.place(2.9f + i*.24f + .23f*cos(wave), -.30f + .18f*sin(wave) + i*.10f,
                        z,.245f-i*.016f,yaw=(if (reverse) 180f else 0f)-9f*sin(wave),
                        pitch=-7f*cos(wave),roll=15f*sin(wave))
                    val flap = if (phase%3.6f < 2.55f) 31f*beat else 3f*beat
                    left.place(0f,0f,0f,roll=-flap)
                    right.place(0f,0f,0f,roll=flap)
                }
            }
            delay(33L)
        }
    } finally {
        if (flock.valid) flock.releaseScene()
    }
}
