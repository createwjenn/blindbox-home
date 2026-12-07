package com.jenn.blindboxworld.content

import android.util.Log
import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.animation.AnimationPlaybackController
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.controller.ControllerActionData
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.hmd.HMDPose
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin

// At the displayed rig scale, the source run travels 1.146 m in 1.292 s.
internal const val TUNG_RUN_METRES_PER_SECOND = .887f
internal data class GroundGait(val walkPace: Float, val runPace: Float, val enterWalk: Float, val leaveWalk: Float) {
    fun clip(speed: Float, previous: String) =
        if (speed < (if (previous == "Walk") leaveWalk else enterWalk)) "Walk" else "Run"
}

private val tungGait = GroundGait(.247f,TUNG_RUN_METRES_PER_SECOND,.38f,.48f)
// Planted toe speeds sampled from Cappuccina’s authored tracks at her displayed height.
internal val cappuccinaGait = GroundGait(.33f,1.06f,.49f,.61f)

// The strawberry rig already completes its running stride at the authored rate.
internal val strawberlinaGait = GroundGait(.29f, 1.52f, .48f, .60f)

internal fun strawberryGroundRate(speed: Float, motion: String): Float =
    if (motion == "Walk") (speed / strawberlinaGait.walkPace).coerceIn(.12f,1.10f)
    else (speed / strawberlinaGait.runPace).coerceIn(.65f,1f)

/** A held stick produces one detent. A held hand or key continues in complete detents. */
internal class VillaOrbit {
    private var stickReady = true
    private var heldSide = 0
    private var repeatIn = 0f

    fun advance(stick: Float, held: Int, dt: Float): Float {
        if (abs(stick) < .35f) stickReady = true
        if (abs(stick) > .68f && stickReady) {
            stickReady = false
            return 45f * sign(stick)
        }
        repeatIn -= dt
        val repeat = held != 0 && (held != heldSide || repeatIn <= 0f)
        heldSide = held
        if (!repeat) return 0f
        repeatIn = .65f
        return 45f * held
    }
}

internal data class StickAxes(val x: Float = 0f, val forward: Float = 0f, val turn: Float = 0f, val pan: Float = 0f, val tilt: Float = 0f)

internal class CourtyardInput : ControllerTrackingProvider.ControllerActionListener {
    val keys = NavigationKeys()
    val actorMoving = androidx.compose.runtime.mutableStateOf(false)
    var handOrbitSide = 0
    var cameraOrbitMoving = false
    var orbitYaw = 180f
    private val jump = java.util.concurrent.atomic.AtomicBoolean(false)
    private var aHeld = false
    private var bHeld = false
    private val exit = java.util.concurrent.atomic.AtomicBoolean(false)
    fun requestExit() { exit.set(true) }
    fun takeExit() = exit.getAndSet(false)
    fun requestJump() { jump.set(true) }
    fun takeJump() = jump.getAndSet(false)
    @Volatile private var physical = StickAxes()
    @Volatile var zoomAxis = 0f
        private set
    var padHeld = false
    var pad = StickAxes()
    override fun onControllerAction(data: ControllerActionData) {
        val a = data.right?.aButtonPressed == true
        if (a && !aHeld) requestJump()
        aHeld = a
        val b = data.right?.bButtonPressed == true
        if (b && !bHeld) requestExit()
        bHeld = b
        zoomAxis = data.right?.thumbstickValue?.y ?: 0f
        val left = data.left?.thumbstickValue
        physical = StickAxes(left?.x ?: 0f, left?.y ?: 0f, data.right?.thumbstickValue?.x ?: 0f)
    }
    fun clear() { handOrbitSide = 0; keys.clear(); jump.set(false); exit.set(false); physical = StickAxes(); pad = StickAxes(); zoomAxis = 0f }

    fun sample(): StickAxes {
        val sticks = physical
        val padMoving = pad.x != 0f || pad.forward != 0f
        val keyboard = keys.sample()
        val movement = if (keyboard != null && (keyboard.x != 0f || keyboard.forward != 0f)) keyboard
            else if (padMoving) pad else sticks
        return StickAxes(movement.x, movement.forward, if (pad.turn != 0f) pad.turn else sticks.turn,
            pan = keyboard?.pan ?: 0f, tilt = keyboard?.tilt ?: 0f)
    }
}

internal fun HMDPose.headingDegrees() = rotation.horizontalHeading()
internal fun Entity.heading() = components[TransformComponent::class.java]?.quaternion?.horizontalHeading() ?: 0f
internal fun Quat.horizontalHeading(): Float {
    val f = rotateVector(Vector3(0f, 0f, -1f))
    return Math.toDegrees(atan2(-f.x, -f.z).toDouble()).toFloat()
}

/** A margin inside the headset view leaves room for the body and one movement frame.
 * Use a narrower margin to resume so tracker noise cannot chatter at the edge. */
internal fun canRunInView(chest: Vector3, wasRunningAllowed: Boolean): Boolean {
    val depth = -chest.z
    val horizontal = if (wasRunningAllowed) .70f else .55f
    val vertical = if (wasRunningAllowed) .53f else .42f
    return depth > .5f && abs(chest.x) < depth * horizontal && abs(chest.y) < depth * vertical
}

/** The character, scenery, pickups and water share the same capture frame. */
internal suspend fun driveWorldActor(
    input: CourtyardInput, actor: Entity, terrain: WorldTerrain, destination: WorldDestination?, figure: FigureInfo,
    garden: Entity, wearables: WorldWearables?, wake: SwimWake, cattle: CowContacts?, headPose: () -> HMDPose?, canDrive: () -> Boolean,
    onPickup: (Int) -> Unit, onExit: () -> Unit,
) {
    // The villa paths and foyer banisters already mark the playable area.
    val showBoundary = terrain.pondLevel == null && figure.id != "tung-tung-tung" && figure.id != "ballerina-capuccina"
    val boundary = if (showBoundary) WorldBoundary(terrain, garden) else null
    val landGait = when (figure.id) {
        "ballerina-capuccina" -> cappuccinaGait
        "strawberlina" -> strawberlinaGait
        "tung-tung-tung" -> tungGait
        else -> null
    }
    val playback = mutableListOf<AnimationPlaybackController>()
    val provider = ControllerTrackingProvider()
    val neckDepth = figure.swimNeckHeight?.let { it * ACTOR_HEIGHT / figure.actorRigHeight / WORLD_SCALE }
    val walker = WorldWalker(terrain, neckDepth, cattle)
    destination?.walker = walker
    var facing = terrain.entryFacing(figure)
    input.orbitYaw = 180f - facing
    val replay = WorldRouteReplay(terrain)
    var swimTime = 0f
    var footY = walker.support
    var lift = 0f
    var velocity = 0f
    val villaOrbit = if (landGait === tungGait) VillaOrbit() else null
    var turnReady = true
    var inView = true
    var lastMovement = 0L
    var currentMotion = ""
    var groundMotionSpeed = 0f
    try {
        // Bind the visible rig during the welcome countdown so play starts with controls ready.
        var meshes = actor.findSkinnedMeshEntity(true)
        for (attempt in 0 until 30) {
            if (meshes.isNotEmpty()) break
            kotlinx.coroutines.delay(100)
            meshes = actor.findSkinnedMeshEntity(true)
        }
        val rigs = meshes.map { mesh ->
            val clips = mesh.getAnimationResources().associateBy { it.getName() }
            Log.i("WorldControls", "Rig clips: ${clips.keys}")
            mesh to clips
        }
        val swimMasks = if (figure.id in setOf("secret-capybara-toilet", "niu-lai", "tung-tung-tung"))
            meshes.flatMap { it.components[ModelComponent::class.java]?.materials?.filterIsInstance<PhysicallyBasedMaterial>().orEmpty() }
        else emptyList()
        var lastMask = -1
        provider.addControllerActionListener(input)
        val tracking = provider.start()
        Log.i("WorldControls", "Controller tracking=$tracking, skinned meshes=${rigs.size}, waterline materials=${swimMasks.size}")
        var previous = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val frameSeconds = (now - previous) * 1e-9f
            val dt = frameSeconds.coerceIn(0f, .25f)
            previous = now
            val axes = if (canDrive()) input.sample() else StickAxes()
            val head = headPose()
            if (input.takeExit()) onExit()
            val turn = if (villaOrbit != null) {
                val held = if (axes.pan != 0f) sign(axes.pan).toInt() else input.handOrbitSide
                villaOrbit.advance(axes.turn, held, dt)
            } else {
                if (abs(axes.turn) < .35f) turnReady = true
                val snap = if (turnReady && abs(axes.turn) > .68f) {
                    turnReady = false
                    30f * sign(axes.turn)
                } else 0f
                snap + axes.pan * 80f * dt
            }
            input.orbitYaw = (input.orbitYaw + turn).mod(360f)
            val magnitude = hypot(axes.x, axes.forward)
            val strength = ((magnitude - .16f) / .84f).coerceIn(0f, 1f)
            val frameX = walker.x
            val frameZ = walker.z
            if (figure.id == "bananito" && canDrive() && !WorldVerification.route) {
                inView = head?.let {
                    val chest = garden.convertPositionTo(actor.pos() + Vector3(0f, ACTOR_HEIGHT * .5f, 0f), null)
                    canRunInView(it.rotation.conjugate().rotateVector(chest - it.position), inView)
                } ?: false
            }
            if (dt > 0f && canDrive()) {
                if (WorldVerification.route) {
                    replay.advance(walker, dt) { index ->
                        Log.i("WorldVerification", "contact ${figure.id} index=$index cell=${walker.cellIndex}")
                        onPickup(index)
                    }
                } else if (strength > 0f) {
                    destination?.cancel()
                    val heading = if (head == null) -input.orbitYaw
                        else garden.convertRotationFrom(head.rotation, null).horizontalHeading()
                    val (dx, dz) = rotY(axes.x / magnitude, -axes.forward / magnitude, heading)
                    if (inView) walker.advance(dx, dz, strength, dt, lift, onPickup)
                } else {
                    destination?.advance(walker, dt, lift, onPickup)
                }
            }
            val speed = if (dt > 0f) hypot(walker.x - frameX, walker.z - frameZ) * WORLD_SCALE / dt else 0f
            if (speed > .01f) {
                val target = Math.toDegrees(atan2(walker.x - frameX, walker.z - frameZ).toDouble()).toFloat()
                val delta = ((target - facing + 540f) % 360f) - 180f
                facing = (facing + delta.coerceIn(-500f * dt, 500f * dt)) % 360f
            }
            boundary?.update(walker.cellIndex, walker.x, walker.z)
            val swimming = figure.alwaysSwimming || walker.swimming
            val support = walker.support
            if (swimming) { lift = 0f; velocity = 0f; swimTime += dt }
            val wasAirborne = lift > 0f
            val jumpPressed = input.takeJump()
            if (jumpPressed && canDrive() && !wasAirborne && !swimming) velocity = 3.4f
            if (canDrive() && (wasAirborne || velocity > 0f)) {
                lift = (lift + velocity * dt - 4.9f * dt * dt).coerceAtLeast(0f)
                velocity = if (lift == 0f) 0f else velocity - 9.8f * dt
            }
            if (canDrive() && (lift != 0f || speed == 0f)) walker.collect(lift, onPickup)
            cattle?.track(walker.x, walker.support+lift/WORLD_SCALE, walker.z)
            val previousFootY = footY
            footY = if (terrain.pondLevel != null) support
                else maxOf(support, footY + (support - footY) * (dt * 14f).coerceAtMost(1f))
            val swimPose = if (swimming && neckDepth != null) (walker.waterDepth / neckDepth).coerceIn(0f, 1f) else 0f
            val bob = if (figure.alwaysSwimming) figure.swimClearance + .018f * sin(swimTime * 1.8f)
                else swimPose * sin(swimTime * 3.4f) * .015f
            val submerged = if (terrain.pondLevel != null)
                ((walker.waterLevel - footY) * WORLD_SCALE - lift - bob).coerceAtLeast(0f)
                else if (swimming) ((walker.waterLevel - footY) * WORLD_SCALE - .035f).coerceAtLeast(0f) else 0f
            if (swimMasks.isNotEmpty()) {
                val cutoff = (submerged / ACTOR_HEIGHT * 254f).toInt().coerceIn(0, 254)
                if (cutoff != lastMask) {
                    swimMasks.forEach { it.setOpacityThreshold(cutoff / 255f) }
                    lastMask = cutoff
                }
            }
            val moving = speed > .01f
            if (moving || lift > 0f) lastMovement = now
            input.actorMoving.value = moving || lift > 0f || now-lastMovement < 180_000_000L
            wake.x = walker.x
            wake.z = walker.z
            wake.level = walker.waterLevel
            wake.immersion = if (terrain.pondLevel != null && neckDepth != null)
                (submerged / (neckDepth * WORLD_SCALE)).coerceIn(0f, 1f) else swimPose
            wake.moving = moving
            // Short gaps at course-cell corners must not restart the stride.
            groundMotionSpeed = if ((landGait === strawberlinaGait || landGait === tungGait) && canDrive() && !swimming && lift == 0f)
                groundMotionSpeed + (speed-groundMotionSpeed)*(1f-exp(-dt/.065f))
            else speed
            val groundMoving = groundMotionSpeed > (if (landGait === strawberlinaGait) .055f else .01f)
            val motion = when {
                figure.alwaysSwimming -> "Swim"
                swimming -> if (moving) "Swim" else "Float"
                lift > 0f -> "Jump"
                groundMoving -> landGait?.clip(groundMotionSpeed,currentMotion) ?: "Run"
                else -> "Idle"
            }
            val motionChanged = motion != currentMotion
            if (motionChanged) {
                for (player in playback) { player.stop(); player.close() }
                playback.clear()
                for ((mesh, clips) in rigs) {
                    val clip = when (motion) {
                        "Swim" -> if (figure.alwaysSwimming) clips["Swim"] else clips["Walk"]
                        "Idle", "Float" -> clips["Walk"]
                        "Jump" -> clips["Jump"] ?: clips["Run"]
                        else -> clips[motion]
                    } ?: continue
                    val player = mesh.playAnimation(clip)
                    if (motion == "Idle" || motion == "Float") { player.setTime(0f); player.pause() }
                    playback += player
                }
                if (WorldVerification.active && figure.id == "ballerina-capuccina")
                    Log.i("WorldControls", "Cappuccina clip=$motion players=${playback.size} speed=$speed")
                else Log.d("WorldControls", "Motion=$motion players=${playback.size}")
                currentMotion = motion
            }
            val striding = motion == "Walk" || motion == "Run"
            val rate = if (striding || motion == "Swim") {
                val cadence = when {
                    figure.alwaysSwimming -> (.52f + .35f * speed).coerceAtMost(1.15f)
                    motion == "Swim" -> .55f
                    landGait === strawberlinaGait -> strawberryGroundRate(groundMotionSpeed,motion)
                    landGait === tungGait && motion == "Run" -> (groundMotionSpeed / tungGait.runPace).coerceAtMost(1.25f)
                    landGait == null -> speed / 1.15f
                    motion == "Walk" -> speed / landGait.walkPace
                    else -> speed / landGait.runPace
                }
                cadence.coerceIn(if (landGait === cappuccinaGait || landGait === strawberlinaGait) .12f else .45f, 2f)
            } else 1f
            if (striding || motion == "Swim") playback.forEach { it.setSpeed(rate) }
            if (WorldVerification.active && landGait === strawberlinaGait && motionChanged)
                Log.i("WorldControls","Strawberlina clip=$motion players=${playback.size} rate=$rate speed=$speed")
            if (playback.isNotEmpty() && !figure.alwaysSwimming) wearables?.pose(motion, motionChanged, frameSeconds, rate)
            val origin = terrain.origin
            val valleyGait = figure.id == "niu-lai"
            if (moving || swimming || wasAirborne || lift > 0f || previousFootY != footY || (valleyGait && motionChanged)) {
                // In rig units, the lowest hoof in Niu Lai's Walk idle frame is
                // .021 below the bind floor. In Run it varies from .05 to .065.
                val soleLift = if (valleyGait && !swimming && lift == 0f)
                    (if (moving) .06f else .021f) * ACTOR_HEIGHT / figure.actorRigHeight else 0f
                actor.place(origin.x + walker.x * WORLD_SCALE, origin.y + footY * WORLD_SCALE + lift + bob + soleLift,
                    origin.z + walker.z * WORLD_SCALE, ACTOR_HEIGHT / figure.actorRigHeight, yaw = facing,
                    pitch = if (figure.alwaysSwimming) sin(swimTime * 1.8f) * 1.2f else if (moving) swimPose * 11f else 0f,
                    roll = if (figure.alwaysSwimming) sin(swimTime * 2.4f) * 1.8f else swimPose * sin(swimTime * 2.4f) * 3f)

            }
        }
    } finally {
        input.actorMoving.value = false
        boundary?.close()
        provider.removeControllerActionListener(input)
        provider.stop()
        input.clear()
        for (clip in playback) { clip.stop(); clip.close() }
    }
}
