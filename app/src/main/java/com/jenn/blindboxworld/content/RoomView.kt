package com.jenn.blindboxworld.content

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.hmd.HMDPose
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sign

internal data class LoftView(val x: Float, val y: Float, val z: Float, val heading: Float)

// The entrance slab in collection_room.py is at (-1.88, +4.28) in glTF X/Z.
internal val doorwayView = LoftView(-1.88f, 1.55f, 3.83f, -15f)
internal val plinthView = LoftView(0f, 1.35f, -.06f, 0f)

/** Return to the same patch of floor by the shop, looking into the living room. */
internal fun viewReturningFromShop(x: Float, z: Float): LoftView =
    LoftView(x, doorwayView.y, z, Math.toDegrees(atan2(x, z).toDouble()).toFloat())

/** The 6.2 Stage converter returns metres relative to the SpatialView's origin.
 * Apply the entity transform separately so locomotion and head-locked controls use their own space. */
internal fun SpatialViewContent.localHitPosition(viewPixels: Vector3, target: Entity): Vector3? {
    val viewRoot = localSpatialCoordinateSpace
    if (viewRoot !is Entity) return null
    val inView = convertPosition(viewPixels, ViewCoordinateSpace.Local, viewRoot)
    return target.convertPositionFrom(inView, viewRoot)
}

internal fun Entity.releaseScene() {
    if (!valid) return
    enabled = false
    removeFromParent()
    destroy()
}

/** Points within a station's front approach area select a full-object view. */
internal fun inStationApproach(x: Float, z: Float, spot: RoomSpot, machine: Boolean): Boolean {
    val (across, front) = rotY(x - spot.x, z - spot.z, if (machine) -GACHA_YAW else 0f)
    return abs(across) <= (if (machine) .95f else .79f) && front in -.15f..1.95f
}

/** If the line of sight to a floor hit passes through an exhibit, stop on its viewing side. */
internal fun stationOccludesFloor(eye: RoomSpot, floor: FloorPoint, station: RoomSpot, machine: Boolean): Boolean {
    val dx = floor.x - eye.x
    val dz = floor.z - eye.z
    val squaredLength = dx * dx + dz * dz
    if (squaredLength < .01f) return false
    val t = ((station.x - eye.x) * dx + (station.z - eye.z) * dz) / squaredLength
    if (t !in 0f..1f) return false
    val cross = hypot(eye.x + dx * t - station.x, eye.z + dz * t - station.z)
    val height = eye.y * (1f - t) - station.y
    return cross <= (if (machine) .51f else .31f) && height in 0f..(if (machine) 1.83f else 1.21f)
}

/** Put the shortcut on clear floor beside the station, including after furniture is moved. */
internal fun stationPad(spot: RoomSpot, machine: Boolean, yaw: Float): LoftView? {
    val clearance = if (machine) 1.12f else .90f
    for (radius in listOf(clearance, clearance + .4f, clearance + .8f)) {
        for (offset in listOf(0f, 35f, -35f, 70f, -70f, 110f, -110f, 180f)) {
            val heading = yaw + offset
            val (dx, dz) = rotY(0f, radius, heading)
            val x = spot.x + dx
            val z = spot.z + dz
            if (RoomFloor.isWalkable(FloorPoint(x,z))) return LoftView(x, 1.55f, z, heading)
        }
    }
    return null
}

internal fun stationView(spot: RoomSpot, machine: Boolean): LoftView =
    shortcutView(if (machine) "machine" else "stand", DecorPose(spot)) ?: doorwayView

internal fun shortcutView(id: String, pose: DecorPose): LoftView? = when (id) {
    "shop" -> stationViewingSpot(pose.at, pose.yaw, 1.85f)
    "machine" -> stationViewingSpot(pose.at, GACHA_YAW + pose.yaw, 2.56f)
    "stand" -> stationViewingSpot(pose.at, pose.yaw, 2.42f)
    "record-player" -> stationViewingSpot(pose.at, pose.yaw, 1.80f)
    else -> null
}

private fun stationViewingSpot(spot: RoomSpot, heading: Float, distance: Float): LoftView? {
    // Prefer the original front. A relocated object near a wall may need an angled approach.
    for (radius in listOf(distance, distance - .18f, distance - .35f)) {
        for (offset in listOf(0f, -15f, 15f, -30f, 30f, -50f, 50f, -75f, 75f, -100f, 100f, -145f, 145f, 180f)) {
            val angle = heading + offset
            val (dx, dz) = rotY(0f, radius, angle)
            val point = FloorPoint(spot.x + dx, spot.z + dz)
            if (RoomFloor.isWalkable(point)) return LoftView(point.x, 1.55f, point.z, angle)
        }
    }
    return null
}

internal fun Entity.alignView(view: LoftView, pose: HMDPose?): Float {
    val yaw = (pose?.headingDegrees() ?: 0f) - view.heading
    place(0f, 0f, 0f, yaw = yaw)
    val eye = convertPositionFrom(pose?.position ?: Vector3(0f, 1.55f, 0f), null)
    val (dx, dz) = rotY(eye.x - view.x, eye.z - view.z, yaw)
    place(dx, eye.y - view.y, dz, yaw = yaw)
    return yaw
}

/** Scroll input is accumulated between render frames. The emulator can also dolly the tracked head. */
internal object ViewZoom {
    private var distance = 0f
    @Synchronized fun scroll(ticks: Float) { distance = (distance + ticks * .75f).coerceIn(-3f, 3f) }
    @Synchronized fun clear() { distance = 0f }
    @Synchronized fun advance(dt: Float): Float {
        val step = distance.coerceIn(-3.5f * dt, 3.5f * dt)
        distance -= step
        return step
    }
}

internal fun axis(value: Float) = sign(value) * ((abs(value) - .16f) / .84f).coerceIn(0f, 1f)

internal enum class Interior(val x: ClosedFloatingPointRange<Float>, val y: ClosedFloatingPointRange<Float>,
                             val z: ClosedFloatingPointRange<Float>) {
    LOFT(-4.05f..3.98f, .25f..3.76f, -4.12f..4.04f),
    LANDING(-3.16f..3.16f, .25f..3.00f, -2.72f..1.80f),
}

private fun moveViewer(root: Entity, from: Vector3, to: Vector3) {
    if (abs(from.x - to.x) + abs(from.z - to.z) + abs(from.y - to.y) < .0001f) return
    val transform = root.components[TransformComponent::class.java] ?: return
    transform.setPosition(root.pos() + transform.quaternion.rotateVector(from - to))
}

internal data class WorldCamera(val rotation: Quat, val position: Vector3)

internal data class WorldViewAnchor(val position: Vector3, val heading: Float) {
    fun rotation(orbitYaw: Float) = EulerAngles(0f, heading + orbitYaw, 0f).toQuat()

    // Nominal framing before testing the tracked eyes against the capture boundary.
    fun follow(orbitYaw: Float, focus: Vector3): WorldCamera {
        val turn = rotation(orbitYaw)
        return WorldCamera(turn, position - turn.rotateVector(focus))
    }
}

internal fun worldViewAnchor(eye: Vector3, headInRoot: Quat): WorldViewAnchor {
    val heading = headInRoot.horizontalHeading()
    // Place the character below eye level without rotating the horizon or the tracked head.
    val horizontal = kotlin.math.sqrt(FOLLOW_DISTANCE * FOLLOW_DISTANCE - FOCUS_DROP * FOCUS_DROP)
    val (dx, dz) = rotY(0f, -horizontal, heading)
    return WorldViewAnchor(eye + Vector3(dx, -FOCUS_DROP, dz), heading)
}

internal const val MAX_WORLD_LOOK_DOWN = 45f

/** A level gaze leaves the original yaw-only frame untouched. The boom rises around
 * the actor as the player looks down. Only the part beyond either limit is removed,
 * around the current eye, so leaning, turning and roll stay under head tracking. */
internal fun WorldViewAnchor.trackedFollow(orbitYaw: Float, focus: Vector3, eye: Vector3,
                                           head: Quat): WorldCamera {
    val forward = head.rotateVector(Vector3(0f, 0f, -1f))
    val pitch = Math.toDegrees(atan2(forward.y, hypot(forward.x, forward.z)).toDouble()).toFloat()
    val clamped = pitch.coerceIn(-MAX_WORLD_LOOK_DOWN, 0f)
    val level = follow(orbitYaw, focus)
    var position = level.position
    if (clamped < 0f) {
        // Ease the initial framing offset out toward the downward limit. At 45°
        // the player looks directly at the character, at the original boom length.
        val initial = kotlin.math.asin(FOCUS_DROP / FOLLOW_DISTANCE)
        val angle = initial + (-clamped / MAX_WORLD_LOOK_DOWN) *
            (Math.toRadians(MAX_WORLD_LOOK_DOWN.toDouble()).toFloat() - initial)
        val rise = FOLLOW_DISTANCE * kotlin.math.sin(angle) - FOCUS_DROP
        val closer = kotlin.math.sqrt(FOLLOW_DISTANCE * FOLLOW_DISTANCE - FOCUS_DROP * FOCUS_DROP) -
            FOLLOW_DISTANCE * kotlin.math.cos(angle)
        val (dx,dz) = rotY(0f, closer, heading)
        position += Vector3(dx, -rise, dz)
    }
    if (pitch == clamped) return WorldCamera(level.rotation, position)
    val yaw = EulerAngles(0f, head.horizontalHeading(), 0f).toQuat()
    val excess = yaw * EulerAngles(pitch - clamped, 0f, 0f).toQuat() * yaw.conjugate()
    return WorldCamera(excess * level.rotation, eye + excess.rotateVector(position - eye))
}

/** Local attachment pose on a turning, uniformly scaled character rig. */
internal data class CharacterCardPose(val position: Vector3, val rotation: Quat)

internal fun characterCardPose(rigRotation: Quat, rigScale: Float, height: Float, cameraFacing: Quat): CharacterCardPose {
    val inverseRig = rigRotation.conjugate()
    return CharacterCardPose(inverseRig.rotateVector(Vector3(0f, height / rigScale, 0f)), inverseRig * cameraFacing)
}

private const val WALK_SPEED = 1.9f
internal const val TURN_SPEED = 80f

internal class RoomMotion {
    var trackedController: ControllerTrackingProvider? = null
    internal val input = CourtyardInput()

    // Position is sampled by floor actions. Only command/arrival state belongs to Compose.
    var position: FloorPoint? = null
        internal set
    var heading: Float = 0f
        private set
    var goal by mutableStateOf<FloorPoint?>(null)
        private set
    var lastArrival: FloorPoint? = null
        private set
    var status by mutableStateOf("Ready")
        private set

    private val path = ArrayDeque<FloorPoint>()
    private var stepX = 0f
    private var stepForward = 0f
    private var stepTurn = 0f
    private var replanned = false
    private var analogMoving = false
    val isNavigating: Boolean get() = analogMoving || goal != null
    private var reportManualStop = false

    private fun describe(point: FloorPoint) = String.format(Locale.ROOT, "%.2f, %.2f", point.x, point.z)

    // Station framing has a finite turn budget. Sampling the live view as an error
    // every frame would rotate the loft against someone looking over their shoulder.
    var goalHeading: Float? = null
        private set
    private var stationTurnRemaining by mutableStateOf(0f)
    private var arrivalFocus by mutableStateOf<RoomSpot?>(null)
    val framingTurnComplete by derivedStateOf { stationTurnRemaining == 0f && arrivalFocus == null }
    // Keep following the accepted route while rejecting new presses, including
    // the final turn in place and the second half of a comfort fade.
    val routeActive get() = goal != null || !framingTurnComplete
    private var stationHeadYaw: Float? = null
    fun walkTo(x: Float, z: Float, facing: Float? = null, focusOnArrival: RoomSpot? = null): Boolean {
        if (routeActive) return false
        val from = position ?: return false
        val target = FloorPoint(x, z)
        if (!x.isFinite() || !z.isFinite() || !RoomFloor.isWalkable(target)) return false
        val distance = hypot(x - from.x, z - from.z)
        val waypoints = RoomFloor.route(from, target)
        if (distance > .015f && waypoints.isEmpty()) return false
        clearSteps()
        reportManualStop = false
        lastArrival = null
        path.clear()
        path.addAll(waypoints)
        goal = target
        goalHeading = facing
        arrivalFocus = focusOnArrival
        stationTurnRemaining = facing?.takeIf { focusOnArrival == null }?.let { signedAngle(heading - it) } ?: 0f
        stationHeadYaw = null
        ViewZoom.clear()
        replanned = false
        if (distance <= .015f) arrived(from) else status = "Walking to ${describe(target)}"
        return true
    }

    fun completeComfortTravel(target: FloorPoint, facing: Float) {
        arrivalFocus = null
        stationTurnRemaining = 0f
        stationHeadYaw = null
        goalHeading = null
        clearSteps()
        observe(target, facing)
        arrived(target)
    }

    fun cancelWalk() {
        goalHeading = null
        arrivalFocus = null
        stationTurnRemaining = 0f
        stationHeadYaw = null
        if (goal != null) status = "Walk canceled"
        path.clear()
        goal = null
        reportManualStop = false
        clearSteps()
    }

    private fun signedAngle(degrees: Float) = ((degrees % 360f + 540f) % 360f) - 180f

    fun steerTowardStation(trackedHeadYaw: Float, dt: Float, viewHeading: Float = heading): Float {
        arrivalFocus?.let { focus ->
            if (goal != null) return 0f
            val at = position ?: return 0f
            val desired = Math.toDegrees(atan2(at.x-focus.x,at.z-focus.z).toDouble()).toFloat()
            val error = signedAngle(viewHeading-desired)
            if (abs(error) <= .6f) {
                arrivalFocus = null
                return 0f
            }
            return error.coerceIn(-TURN_SPEED*dt,TURN_SPEED*dt)
        }
        if (stationTurnRemaining == 0f) return 0f
        val initialYaw = stationHeadYaw ?: trackedHeadYaw.also { stationHeadYaw = it }
        if (abs(signedAngle(trackedHeadYaw - initialYaw)) >= 4f) {
            stationTurnRemaining = 0f
            return 0f
        }
        val step = stationTurnRemaining.coerceIn(-TURN_SPEED * dt, TURN_SPEED * dt)
        stationTurnRemaining -= step
        return step
    }

    /** Discrete equivalents for accessible clicks and directional pad taps. */
    fun nudge(x: Float = 0f, forward: Float = 0f, turn: Float = 0f): Boolean {
        if (position == null || routeActive) return false
        cancelWalk()
        status = if (turn != 0f) "Turning" else "Stepping"
        reportManualStop = true
        stepX = (stepX + x * .40f).coerceIn(-2f, 2f)
        stepForward = (stepForward + forward * .40f).coerceIn(-2f, 2f)
        stepTurn = (stepTurn + turn * 20f).coerceIn(-90f, 90f)
        return true
    }

    private fun clearSteps() { stepX = 0f; stepForward = 0f; stepTurn = 0f }

    var handTurn = 0

    /** Pause virtual travel without losing the origin needed by explicit menu actions. */
    fun park(at: FloorPoint, facing: Float) {
        cancelWalk()
        analogMoving = false
        ViewZoom.clear()
        observe(at, facing)
    }

    internal fun controls(dt: Float, enableTurn: Boolean): StickAxes {
        val axes = input.sample()
        val following = routeActive
        val x = if (following) 0f else axis(axes.x)
        val forward = if (following) 0f else axis(axes.forward)
        val turn = if (enableTurn) worldTurn(axes, handTurn, dt) else 0f
        if (following) ViewZoom.clear()
        val wheel = if (following) 0f else ViewZoom.advance(dt)
        val walking = x != 0f || forward != 0f || wheel != 0f || turn != 0f
        if (turn != 0f) {
            // Looking around during a routed walk releases auto-facing, not the destination.
            stationTurnRemaining = 0f
            arrivalFocus = null
            goalHeading = null
        }
        if (walking && goal == null) {
            if (!analogMoving) status = "Moving"
            reportManualStop = true
        }
        analogMoving = walking
        val stride = WALK_SPEED * dt
        val rotation = TURN_SPEED * dt
        val sx = stepX.coerceIn(-stride, stride)
        val sf = stepForward.coerceIn(-stride, stride)
        val st = stepTurn.coerceIn(-rotation, rotation)
        stepX -= sx; stepForward -= sf; stepTurn -= st
        val length = hypot(x, forward).coerceAtLeast(1f)
        return StickAxes(x * stride / length + sx, forward * stride / length + sf + wheel, turn + st)
    }

    internal fun observe(at: FloorPoint, facing: Float) {
        position = at
        heading = facing
        if (reportManualStop && !analogMoving && stepX == 0f && stepForward == 0f && stepTurn == 0f) {
            reportManualStop = false
            status = String.format(Locale.ROOT, "At %.2f, %.2f, heading %.0f°", at.x, at.z, facing)
        }
    }

    internal fun follow(from: FloorPoint, distance: Float): FloorPoint {
        val target = goal ?: return from
        var current = from
        var remaining = distance
        while (remaining > 0f && path.isNotEmpty()) {
            val waypoint = path.first()
            val dx = waypoint.x - current.x
            val dz = waypoint.z - current.z
            val length = hypot(dx, dz)
            if (length < .001f) { path.removeFirst(); continue }
            val step = minOf(length, remaining)
            val x = dx * step / length
            val z = dz * step / length
            val next = RoomFloor.step(current, x, z)
            val missed = hypot(next.x - (current.x + x), next.z - (current.z + z))
            current = next
            if (missed > .003f) {
                val replacement = if (replanned) emptyList() else RoomFloor.route(current, target)
                if (replacement.isEmpty()) cancelWalk() else {
                    path.clear()
                    path.addAll(replacement)
                    replanned = true
                }
                return current
            }
            remaining -= step
            if (step == length) { path.removeFirst(); replanned = false }
        }
        if (path.isEmpty() && hypot(current.x - target.x, current.z - target.z) <= .015f) arrived(current)
        return current
    }

    private fun arrived(at: FloorPoint) {
        path.clear()
        lastArrival = at
        goal = null
        status = "Arrived at ${describe(at)}"
    }
}

internal suspend fun navigateInterior(
    root: Entity, interior: Interior, rootYaw: () -> Float, pose: () -> HMDPose?,
    motion: RoomMotion = RoomMotion(), onYawChanged: (Float) -> Unit = {}, onStepBack: () -> Unit = {},
    navigationAllowed: () -> Boolean = { true },
    comfort: () -> Boolean = { false }, transition: suspend (() -> Unit) -> Unit = { it() },
) {
    val provider = runCatching { ControllerTrackingProvider() }.getOrNull()
    ViewZoom.clear()
    try {
        // Physical controllers are optional on the emulator and during hand-only interaction.
        runCatching {
            motion.trackedController = provider
            provider?.addControllerActionListener(motion.input)
            provider?.start()
        }
        var previous = withFrameNanos { it }
        var lastRoot: Vector3? = null
        var lastYaw = 0f
        while (true) {
            val now = withFrameNanos { it }
            val resumed = now - previous > 1_000_000_000L
            val dt = ((now - previous) * 1e-9f).coerceIn(0f, .05f)
            previous = now
            if (!root.valid) break
            val head = pose()
            // A modal deliberately suspends locomotion, but B must still dismiss it.
            if (motion.input.takeExit()) { onStepBack(); continue }
            if (head == null) {
                motion.position = null
                motion.cancelWalk()
                ViewZoom.clear()
                lastRoot = null
                continue
            }
            var yaw = rootYaw()
            if (!navigationAllowed()) {
                val eye = root.convertPositionFrom(head.position, null)
                motion.park(FloorPoint(eye.x, eye.z), head.headingDegrees() - yaw)
                lastYaw = yaw
                lastRoot = root.pos()
                continue
            }
            if (resumed && interior == Interior.LOFT) {
                // The tracking origin can move when the headset wakes on a different surface.
                val last = motion.position
                if (last != null) {
                    yaw = root.alignView(LoftView(last.x, doorwayView.y, last.z, motion.heading), head)
                    onYawChanged(yaw)
                }
            }
            val local = root.convertPositionFrom(head.position, null)
            val current = FloorPoint(local.x, local.z)
            val origin = root.pos()
            val lastOrigin = lastRoot
            val aligned = lastOrigin != null && abs(yaw - lastYaw) < .001f &&
                abs(origin.x - lastOrigin.x) < .001f && abs(origin.z - lastOrigin.z) < .001f
            val last = motion.position
            val inLoft = interior == Interior.LOFT
            // Track physical steps through the same floor obstacles; explicit camera alignments
            // establish a new starting location (door, stand, machine, or world return).
            val from = if (!inLoft) current else if (aligned && last != null) {
                RoomFloor.step(last, current.x - last.x, current.z - last.z)
            } else {
                if (last != null) motion.cancelWalk()
                RoomFloor.step(current, 0f, 0f)
            }
            val comfortTarget = motion.goal
            if (inLoft && comfort() && comfortTarget != null) {
                val facing = motion.goalHeading ?: motion.heading
                transition {
                    val currentHead = pose() ?: head
                    val height = root.convertPositionFrom(currentHead.position, null).y
                    val newYaw = root.alignView(LoftView(comfortTarget.x, height, comfortTarget.z, facing), currentHead)
                    onYawChanged(newYaw)
                }
                if (motion.goal == comfortTarget) motion.completeComfortTravel(comfortTarget, facing)
                lastYaw = rootYaw()
                lastRoot = root.pos()
                previous = withFrameNanos { it }
                continue
            }
            val controls = motion.controls(dt, inLoft)
            val turn = controls.turn + motion.steerTowardStation(head.headingDegrees(), dt, head.headingDegrees()-yaw)
            if (turn != 0f) {
                // Turn the room around the tracked eyes, preserving the viewer's local position.
                yaw = (yaw + turn) % 360f
                root.components[TransformComponent::class.java]?.setEulerAngles(EulerAngles(0f, yaw, 0f))
                moveViewer(root, root.convertPositionFrom(head.position, null), local)
                onYawChanged(yaw)
            }
            val (dx, dz) = rotY(controls.x, -controls.forward, head.headingDegrees() - yaw)
            val next = when {
                !inLoft -> FloorPoint((from.x + dx).coerceIn(interior.x), (from.z + dz).coerceIn(interior.z))
                motion.goal != null -> motion.follow(from, WALK_SPEED * dt)
                dx != 0f || dz != 0f -> RoomFloor.step(from, dx, dz)
                else -> from
            }
            moveViewer(root, local, Vector3(next.x, local.y.coerceIn(interior.y), next.z))
            motion.observe(next, head.headingDegrees() - yaw)
            lastYaw = yaw
            lastRoot = root.pos()
        }
    } finally {
        runCatching { provider?.removeControllerActionListener(motion.input) }
        motion.trackedController = null
        runCatching { provider?.stop() }
        motion.input.clear()
        motion.cancelWalk()
        motion.position = null
        ViewZoom.clear()
    }
}

internal const val FOCUS_DROP = .82f
internal const val WORLD_FOCUS_HEIGHT = ACTOR_HEIGHT * .65f

/** Advance immediately after the actor in the same spatial update. */
internal fun worldFollower(
    root: Entity, garden: Entity, actor: Entity, terrain: WorldTerrain, input: CourtyardInput,
    onFramed: () -> Unit, updateCard: (Quat) -> Unit,
): (HMDPose, Float, WorldWalker) -> Unit {
    val transform = checkNotNull(garden.components[TransformComponent::class.java])
    var opening: WorldViewAnchor? = null
    var followGround: Float? = null
    var clearance = 1f
    var framed = false
    var lastYaw = input.orbitYaw
    return frame@{ head, dt, walker ->
        val eyeInRoot = root.convertPositionFrom(head.position, null)
        val tracked = root.convertRotationFrom(head.rotation, null)
        val anchor = opening ?: worldViewAnchor(eyeInRoot, tracked)
            .also { opening = it }
        val checkView = WorldVerification.view
        if (checkView != null && WorldVerification.active) {
            val view = EulerAngles(0f,checkView.yaw,0f).toQuat() * EulerAngles(checkView.pitch,0f,0f).toQuat()
            val orientation = root.convertRotationFrom(head.rotation,null) * view.conjugate()
            updateCard(view)
            transform.setQuaternion(orientation)
            transform.setPosition(eyeInRoot-orientation.rotateVector(terrain.origin+checkView.eye*WORLD_SCALE))
            return@frame
        }
        val at = actor.pos()
        val ground = terrain.origin.y + walker.support * WORLD_SCALE
        // Follow the terrain, independent of the animated rig, jumps and individual stair risers.
        val prior = followGround ?: ground
        val height = if (abs(ground-prior) < .001f) ground
            else prior + ((ground-prior) * (1f-kotlin.math.exp(-9f*dt))).coerceIn(-3f*dt,3f*dt)
        followGround = height
        val inspection = WorldVerification.focus
        val focus = inspection ?: Vector3(at.x, height + WORLD_FOCUS_HEIGHT, at.z)
        input.cameraOrbitMoving = input.orbitYaw != lastYaw
        lastYaw = input.orbitYaw
        val camera = anchor.trackedFollow(input.orbitYaw, focus, eyeInRoot, tracked)
        // Include physical leaning in the requested eye position. Pull in before
        // crossing a gap, then ease back out to the normal 3.2 m follow distance.
        val wanted = camera.rotation.conjugate().rotateVector(eyeInRoot - camera.position) - focus
        val limit = if (inspection != null) 1f else terrain.cameraFraction(walker.cellIndex,
            walker.x, walker.z, wanted.x / WORLD_SCALE, wanted.z / WORLD_SCALE)
        clearance = minOf(limit, clearance + dt * .85f)
        val correction = if (clearance == 1f) Vector3.ZERO else
            camera.rotation.rotateVector(wanted * (1f - clearance))
        transform.setQuaternion(camera.rotation)
        transform.setPosition(camera.position + correction)
        val depression = atan2(wanted.y - FOCUS_DROP, hypot(wanted.x, wanted.z))
        val faceViewer = EulerAngles(-Math.toDegrees(depression.toDouble()).toFloat(), 0f, 0f).toQuat()
        updateCard(anchor.rotation(input.orbitYaw).conjugate() *
            EulerAngles(0f, anchor.heading, 0f).toQuat() * faceViewer)
        if (!framed) {
            framed = true
            onFramed()
        }
    }
}
