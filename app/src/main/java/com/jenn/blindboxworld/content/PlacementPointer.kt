package com.jenn.blindboxworld.content

import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.delay
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.body.BodyJoint
import com.pico.spatial.tracking.body.BodyTrackingProvider
import com.pico.spatial.tracking.eye.EyeTrackingProvider
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.tracking.hmd.HMDPose
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandJoint.Index
import kotlin.math.sqrt

/** Tracks the active pointing hand or gaze for placement and ground navigation. */
internal class PlacementPointer(private val motion: RoomMotion, private val hand: HandTrackingProvider?) {
    companion object {
        // Landing and room use separate pointers; request consent only once per Activity.
        private val consentRequested = java.util.WeakHashMap<Activity, Boolean>()
    }
    private val eyes = EyeTrackingProvider()
    private val body = BodyTrackingProvider
    private val sessions = mutableListOf<DataProvider<*>>()
    private val forward = Vector3(0f, 0f, -1f)

    private val optionalSensors = mapOf<DataProvider<*>, String>(
        eyes to "com.picovr.permission.EYE_TRACKING",
    )
    private var placing = false
    private var placementHand: Boolean? = null // true = right; held for the entire placement
    private var lastPlacementRay: Pair<Vector3, Vector3>? = null

    private var activity: Activity? = null
    var canEnableSensors by mutableStateOf(false)
        private set

    private fun startOnce(provider: DataProvider<*>) {
        if (provider.state == DataProvider.State.STARTED || provider.state == DataProvider.State.PENDING) return
        if (runCatching { provider.start() }.isSuccess && provider !in sessions) sessions.add(provider)
    }

    fun refresh(host: Activity?, placing: Boolean) {
        activity = host
        if (this.placing != placing) {
            this.placing = placing
            placementHand = null
            lastPlacementRay = null
        }
        var canEnable = false
        for ((provider, permission) in optionalSensors) {
            if (provider.supportState == DataProvider.SupportState.DEVICE_NOT_SUPPORTED) continue
            if (host?.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) startOnce(provider)
            else if (host != null && provider in sessions) startOnce(provider)
            else if (host != null) canEnable = true
        }
        canEnableSensors = canEnable
        if (placing && body.supportState == DataProvider.SupportState.SUPPORTED) startOnce(body)
        else if (!placing && sessions.remove(body)) runCatching { body.stop() }
    }

    fun requestInitialConsent() {
        val host = activity ?: return
        if (!canEnableSensors || consentRequested.containsKey(host)) return
        consentRequested[host] = true
        enableSensors()
    }

    fun enableSensors() {
        val host = activity ?: return
        val permissions = mutableListOf<String>()
        for ((provider, permission) in optionalSensors) {
            if (provider in sessions || provider.supportState == DataProvider.SupportState.DEVICE_NOT_SUPPORTED) continue
            // Some ROMs broker tracking consent in a spatial system panel instead of PackageManager.
            if (runCatching { host.packageManager.getPermissionInfo(permission, 0) }.isSuccess &&
                host.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) permissions.add(permission)
            else startOnce(provider)
        }
        if (permissions.isNotEmpty()) host.requestPermissions(permissions.toTypedArray(), 410)
    }

    fun stop() {
        sessions.forEach { runCatching { it.stop() } }
        sessions.clear()
        activity = null
        canEnableSensors = false
    }

    private fun aim(position: Vector3, rotation: Quat): Pair<Vector3, Vector3>? {
        val d = rotation.rotateVector(forward)
        if (!position.x.isFinite() || !position.y.isFinite() || !position.z.isFinite() ||
            !(d.x*d.x + d.y*d.y + d.z*d.z in .90f..1.1f)) return null
        return position to d
    }

    /** Eye-only feedback never substitutes hand aim or head-forward for real gaze. */
    fun gazeRay(): Pair<Vector3, Vector3>? =
        eyes.latestData?.eyePose?.let { aim(it.position, it.rotation) }

    var turnCue = 0

    fun pointingSide(head: HMDPose): Int {
        val data = hand?.latestData ?: return 0
        val rightAxis = head.rotation.rotateVector(Vector3(1f,0f,0f))
        return combinedPointDirection(
            lateralPointDirection(data.left, rightAxis),
            lateralPointDirection(data.right, rightAxis)
        )
    }

    val hasTrackedAim: Boolean get() = hand?.latestData?.let {
        it.rightAim?.isReady == true || it.leftAim?.isReady == true
    } == true || eyes.latestData?.eyePose != null

    fun ray(head: HMDPose, ground: Boolean = false): Pair<Vector3, Vector3> {
        hand?.latestData?.let { h ->
            val right = h.rightAim?.takeIf { it.isReady }
            val left = h.leftAim?.takeIf { it.isReady }
            if (placing && placementHand == null && (right != null || left != null)) {
                val forward = head.rotation.rotateVector(this.forward)
                fun reach(position: Vector3): Float {
                    val delta = position - head.position
                    return delta.x * forward.x + delta.y * forward.y + delta.z * forward.z
                }
                placementHand = right != null && (left == null ||
                    reach(right.aimPose.position) >= reach(left.aimPose.position))
            }
            val pointing = if (placing) {
                if (placementHand == true) right else left
            } else listOfNotNull(right, left).maxByOrNull { it.aimValue }
            pointing?.aimPose?.let { aim(it.position, it.rotation) }?.let {
                if (placing) lastPlacementRay = it
                return it
            }
            // Tracking loss freezes the preview instead of transferring it to the other hand.
            if (placing && placementHand != null) lastPlacementRay?.let { return it }
        }
        if (ground) eyes.latestData?.eyePose?.let { aim(it.position, it.rotation) }?.let { return it }
        motion.trackedController?.latestData?.let { c ->
            (c.right ?: c.left)?.let { aim(it.position, it.rotation) }?.let { return it }
        }
        body.latestData?.bodyPose?.bodyJoints?.let { joints ->
            // Only interpret an extended arm as intent. Relaxing it restores gaze aiming.
            fun arm(shoulder: BodyJoint.Index, elbow: BodyJoint.Index, wrist: BodyJoint.Index): Pair<Vector3, Vector3>? {
                val s = joints.firstOrNull { it.index == shoulder }?.position ?: return null
                val e = joints.firstOrNull { it.index == elbow }?.position ?: return null
                val w = joints.firstOrNull { it.index == wrist }?.position ?: return null
                val x = w.x-e.x; val y = w.y-e.y; val z = w.z-e.z
                val reachX = w.x-s.x; val reachZ = w.z-s.z
                val length = sqrt(x*x+y*y+z*z)
                if (reachX*reachX + reachZ*reachZ < .35f*.35f || length !in 0.12f..0.48f) return null
                return w to Vector3(x/length,y/length,z/length)
            }
            arm(BodyJoint.Index.RIGHT_SHOULDER,BodyJoint.Index.RIGHT_ELBOW,BodyJoint.Index.RIGHT_WRIST)?.let { return it }
            arm(BodyJoint.Index.LEFT_SHOULDER,BodyJoint.Index.LEFT_ELBOW,BodyJoint.Index.LEFT_WRIST)?.let { return it }
        }
        eyes.latestData?.eyePose?.let { aim(it.position, it.rotation) }?.let { return it }
        return head.position to head.rotation.rotateVector(forward)
    }
}

/** The index direction is relative to the viewer, independent of which hand made the pose. */
internal fun lateralPointDirection(hand: HandPose?, rightAxis: Vector3): Int {
    if (hand == null) return 0
    fun joint(index: Index) = hand.handJoints.firstOrNull { it.index == index }?.position
    val palm = joint(Index.PALM) ?: return 0
    val base = joint(Index.INDEX_PROXIMAL) ?: return 0
    val tip = joint(Index.INDEX_TIP) ?: return 0
    val index = tip - base
    val length = index.length()
    val reach = (tip - palm).length()
    if (length !in .035f.. .14f || reach < (base - palm).length() + length * .45f) return 0
    // The thumb can be upright. Only its actual contact with the index means a pinch.
    if (joint(Index.THUMB_TIP)?.let { (it - tip).length() < length * .30f } == true) return 0
    fun folded(finger: Index) = joint(finger)?.let { (it - palm).length() < reach * .80f } == true
    if (!folded(Index.MIDDLE_TIP) || !(folded(Index.RING_TIP) || folded(Index.LITTLE_TIP))) return 0
    val lateral = (index.x * rightAxis.x + index.y * rightAxis.y + index.z * rightAxis.z) / length
    return when {
        lateral > .68f -> 1
        lateral < -.68f -> -1
        else -> 0
    }
}

internal fun combinedPointDirection(left: Int, right: Int) = (left + right).coerceIn(-1, 1)

@Composable
internal fun rememberPlacementPointer(placing: Boolean, motion: RoomMotion): PlacementPointer {
    val context = LocalContext.current
    val activity = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()
    }
    val hands = LocalHands.current
    val pointer = remember(motion, hands) { PlacementPointer(motion, hands) }
    androidx.compose.runtime.SideEffect { pointer.refresh(activity, placing) }
    LaunchedEffect(pointer, placing, activity) {
        while (true) {
            pointer.refresh(activity, placing)
            pointer.requestInitialConsent()
            delay(750)
        }
    }
    DisposableEffect(pointer) {
        onDispose { pointer.stop() }
    }
    return pointer
}
