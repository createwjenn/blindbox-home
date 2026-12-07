package com.jenn.blindboxworld.content

import androidx.compose.runtime.withFrameNanos
import android.util.Log
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.*

/** The mask follows the physical head. Only virtual locomotion drives its opacity. */
internal suspend fun motionVignette(
    headLayer: Entity, sceneFrame: Entity, moving: () -> Boolean, turnCue: () -> Int
) {
    val texture = TextureResource.load("comfort/peripheral-mask.png", LoadType.FROM_ASSETS)
    val quad = MeshModel(
        listOf(Vector3(-1.6f,-1.6f,-1f), Vector3(1.6f,-1.6f,-1f),
            Vector3(1.6f,1.6f,-1f), Vector3(-1.6f,1.6f,-1f)),
        listOf(0,1,2,0,2,3),
        uv0 = listOf(Vector2(0f,0f), Vector2(1f,0f), Vector2(1f,1f), Vector2(0f,1f))
    )
    val mesh = MeshResource.createWithMeshModel(quad, null, "motion-vignette")
    val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4.WHITE)
        setBaseColorTexture(texture)
        setDepthTest(false)
        setDepthWrite(false)
        setApplyToneMapping(false)
        setCullingMode(MaterialCullingMode.NONE)
    }
    val mask = Entity().apply {
        components.set(TransformComponent()); components.set(ModelComponent(mesh,material))
        headLayer.addChild(this); enabled=false
    }
    val cue = PointTurnCue(headLayer)
    try {
        val transform = sceneFrame.components[TransformComponent::class.java] ?: return
        val forward = Vector3(0f,0f,-1f)
        var p = transform.position
        var f = transform.quaternion.rotateVector(forward)
        var last = withFrameNanos { it }
        var strength = 0f
        var visible = false
        var lastSide = 0
        while (sceneFrame.valid && mask.valid) {
            val now = withFrameNanos { it }
            val dt = ((now-last)*1e-9f).coerceIn(.001f,.1f)
            val live = sceneFrame.components[TransformComponent::class.java] ?: break
            val nextP = live.position
            val nextF = live.quaternion.rotateVector(forward)
            val speed = max((nextP-p).length()/dt,(nextF-f).length()*2f/dt)
            val side = turnCue()
            cue.update(side, dt)
            val goal = if (moving()) 1f else ((speed-.04f)/.55f).coerceIn(0f,1f)
            strength += (goal-strength)*(1f-exp(-dt*(if(goal>strength) 16f else 6f)))
            val show = strength > .015f
            if (show != visible) {
                mask.enabled = show
                visible = show
                Log.d("BlindboxComfort", "Movement vignette visible=$show")
            }
            if (show) material.setOpacity(strength)
            if (side != lastSide) {
                Log.d("BlindboxComfort", "Point turn direction=$side")
                lastSide = side
            }
            last=now; p=nextP; f=nextF
        }
    } finally {
        cue.close()
        if(mask.valid) mask.releaseScene()
        mesh.close(); material.close(); texture.close()
    }
}

internal const val POINT_TURN_HOLD_MS = 300L
internal const val POINT_TURN_RATE = 55f

/** A held point turns continuously. Release or reversal immediately stops the old turn. */
internal class PointTurnLatch {
    private var direction = 0
    private var since = 0L
    fun sample(side: Int, now: Long): Int {
        if (side != direction) { direction=side; since=now }
        return if (now-since >= POINT_TURN_HOLD_MS) direction else 0
    }
}
