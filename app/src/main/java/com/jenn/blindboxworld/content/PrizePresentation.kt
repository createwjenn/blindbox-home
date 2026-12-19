package com.jenn.blindboxworld.content

import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.PointLightComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.sin

internal class PrizePackage(val body: Entity, val pieces: Map<String, Entity>)

/** Stream the printed panels while the closed prize is still visible in the machine. */
internal suspend fun preparePrizePackage(holder: Entity, prize: DrawPrize): PrizePackage {
    val body = Entity().apply { components.set(TransformComponent()); enabled = false }
    holder.addChild(body)
    val shell = (prize as? DrawPrize.Wearable)?.shell?.removePrefix("gumball-")
    val labels = if (shell == null) listOf("lid", "front", "right", "back", "left", "base") else listOf("upper", "lower")
    val pieces = mutableMapOf<String, Entity>()
    try {
        for (label in labels) {
            val part = Entity.loadSuspend("asset://props/opening/${shell ?: "box"}-$label.glb")
            if (!holder.valid || !body.valid || !body.addChild(part)) {
                part.releaseScene()
                throw CancellationException("Prize closed while loading")
            }
            pieces[label] = part
        }
        return PrizePackage(body, pieces)
    } catch (failure: Exception) {
        body.releaseScene()
        throw failure
    }
}

/** A head-aligned little stage, independent of the room and its blurred background. */
internal suspend fun presentPrize(head: Entity, prize: DrawPrize, prepared: PrizePackage, reward: Entity,
                                  sfx: Sfx, pulse: () -> Unit, alreadyOwned: Boolean, afterReveal: suspend (Entity,Entity) -> Unit) {
    val stage = Entity().apply { components.set(TransformComponent()); place(0f, 0f, -1.30f) }
    val packaging = prepared.body
    val pieces = prepared.pieces
    head.addChild(stage)
    stage.addChild(packaging)
    stage.addChild(Entity().apply {
        components.set(TransformComponent())
        components.set(PointLightComponent(Color4(1f, .96f, .92f, 1f), 88f, 2.8f))
        place(-.52f, .62f, .64f)
    })
    val box = prize is DrawPrize.Figure
    try {
        val scale = if (box) .58f else .245f
        val centreY = if (box) -.49f * scale else 0f
        packaging.place(0f, centreY, 0f, scale)
        packaging.enabled = true
        reward.enabled = false
        stage.addChild(reward)
        sfx.play(packaging, "charge_hum", .85f)
        tween(.52f) { t ->
            packaging.place(0f, centreY, 0f, scale, roll = sin(t * 48f) * 3f * t)
        }
        sfx.play(packaging, "lid_pop")
        if (box) sfx.play(packaging, "seal_tear", .85f)
        pulse()
        tween(1.05f) { t ->
            val lift = easeOut((t / .58f).coerceAtMost(1f))
            val tear = easeOut(((t - .16f) / .84f).coerceIn(0f, 1f))
            if (box) {
                pieces.getValue("lid").place(.09f * lift, .82f * lift, -.18f * lift, roll = -14f * lift)
                pieces.getValue("front").place(0f, -.22f * tear, .64f * tear, pitch = 74f * tear)
                pieces.getValue("back").place(0f, -.22f * tear, -.64f * tear, pitch = -74f * tear)
                pieces.getValue("right").place(.62f * tear, -.23f * tear, 0f, roll = -74f * tear)
                pieces.getValue("left").place(-.62f * tear, -.23f * tear, 0f, roll = 74f * tear)
                pieces.getValue("base").place(0f, -.46f * tear, 0f)
            } else {
                pieces.getValue("upper").place(-.74f * lift, 1.38f * lift, -.16f * lift, roll = 40f * lift)
                pieces.getValue("lower").place(.64f * lift, -1.22f * lift, .04f * lift, roll = -32f * lift)
            }
            if (t > .22f) {
                val reveal = easeOut(((t - .22f) / .78f).coerceIn(0f, 1f))
                reward.enabled = true
                val foot = if (box) -.26f else 0f
                reward.place(0f, foot - .04f * (1f-reveal), .10f, .53f * reveal.coerceAtLeast(.001f), yaw = 25f * (1f-reveal))
            }
            packaging.setOpacity(((1f-t)/.40f).coerceIn(0f, 1f))
        }
        packaging.enabled = false
        sfx.play(reward, (prize as? DrawPrize.Figure)?.let { infoOf(it.id).rarity.sfx } ?: "reveal_rare")
        pulse()
        if (prize is DrawPrize.Wearable) {
            val message = if (alreadyOwned) "Already in your accessory library" else "Added to your accessory library"
            val sign = RoomSign(stage, "accessoryReceipt", .91f, .16f)
            try {
                sign.entity.place(0f, -.31f, .08f)
                sign.entity.components.set(com.pico.spatial.core.ecs.AccessibilityComponent(prize.item.name, message)
                    .apply { isAccessibilityElement = true })
                sign.show(message) { accessoryReceiptImage(prize.item.name, message) }
                delay(1900)
                tween(.48f) { t ->
                    val opacity = 1f - easeInOut(t)
                    reward.setOpacity(opacity)
                    sign.entity.setOpacity(opacity)
                }
            } finally {
                sign.close()
            }
        } else delay(1800)
        afterReveal(stage,reward)
    } finally {
        if (reward.valid && reward.getParent() == stage) reward.removeFromParent()
        stage.releaseScene()
    }
}

/** The reveal stage owns the burst. The interactive machine coin stays in its slot. */
internal suspend fun burstIntoCoins(stage: Entity, reward: Entity, sfx: Sfx) {
    val template = Entity.loadSuspend("asset://props/coin.glb")
    val coins = List(DUPLICATE_COINS) { i ->
        val coin = if (i == 0) template else template.clone(Entity.CloneOptions(true, true))
        coin?.apply { enabled = false; stage.addChild(this) }
    }
    sfx.play(reward, "spark_catch", .6f)
    reward.enabled = false
    tween(.72f) { t ->
        val radius = .34f * easeOut(t)
        coins.forEachIndexed { i, coin ->
            val angle = i * 2f * kotlin.math.PI.toFloat() / coins.size
            coin?.enabled = true
            coin?.place(radius * sin(angle), radius * kotlin.math.cos(angle) + .15f*t - .4f*t*t,
                .10f, 2.2f * (1f - t*t).coerceAtLeast(.001f), yaw = 360f*t, pitch = 90f)
        }
    }
}
