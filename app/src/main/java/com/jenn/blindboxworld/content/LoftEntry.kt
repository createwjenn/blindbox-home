package com.jenn.blindboxworld.content

import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.PointLightComponent
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal fun exitBlindboxGame(context: android.content.Context) {
    val activity = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<android.app.Activity>().firstOrNull()
    if (activity != null) activity.finishAndRemoveTask()
    else context.getSystemService(android.app.ActivityManager::class.java).appTasks
        .forEach { it.finishAndRemoveTask() }
}

@Composable
fun BlindboxExperience() {
    var entered by remember { mutableStateOf(false) }
    val entry = remember { EntryLoad() }
    var discovery by remember { mutableStateOf(RoomDiscovery()) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tracking = remember { runCatching { HMDTrackingProvider() }.getOrNull() }
    LaunchedEffect(tracking) {
        try {
            while (true) {
                tracking?.ensureTrackingStarted()
                delay(750)
            }
        } finally { runCatching { tracking?.stop() } }
    }
    if (entered) HomeStage(tracking, entry, discovery) {
        entry.clear()
        entered = false
    } else DoorLanding(tracking, entry, reset = {
        resetPlayerProgress(context.getSharedPreferences("blindbox", android.content.Context.MODE_PRIVATE))
        discovery = RoomDiscovery()
    }) {
        scope.launch {
            entry.begin()
            delay(220) // Present the black loader before replacing the landing's spatial scene.
            entered = true
        }
    }
    LaunchedEffect(entry.percent == 100) {
        if (entry.percent == 100) { delay(250); entry.clear() }
    }
}

@Composable
private fun DoorLanding(tracking: HMDTrackingProvider?, entry: EntryLoad, reset: () -> Unit, enter: () -> Unit) {
    val scope = rememberCoroutineScope()
    var transitionAnchor by remember { mutableStateOf<Entity?>(null) }
    var transitionPanel by remember { mutableStateOf<Entity?>(null) }
    val maskScale=3.5f/LocalPhysicalLengthConverter.current.dpToLength(1024.dp,LengthUnit.Meters)
    LaunchedEffect(transitionAnchor) {
        while(true) {
            withFrameNanos { }
            tracking?.latestData?.hmdPose?.let { pose ->
                transitionAnchor?.components?.get(TransformComponent::class.java)?.apply {
                    setPosition(pose.position);setQuaternion(pose.rotation)
                }
            }
        }
    }
    var entranceFrame by remember { mutableStateOf<Entity?>(null) }
    var entranceDoor by remember { mutableStateOf<Entity?>(null) }
    var entranceCenter by remember { mutableStateOf<Vector3?>(null) }
    var recoverDoor by remember { mutableStateOf<Entity?>(null) }
    var exitButton by remember { mutableStateOf<Entity?>(null) }
    var landingRoot by remember { mutableStateOf<Entity?>(null) }
    LaunchedEffect(entry.active, landingRoot, transitionPanel) {
        landingRoot?.enabled = !entry.active
        transitionPanel?.enabled = entry.active
    }
    fun recenterDoor(useViewDirection: Boolean = true) {
        val root = landingRoot ?: return
        val frame = entranceFrame ?: return
        val door = entranceDoor ?: return
        val head = tracking?.latestData?.hmdPose ?: return
        val forward = head.rotation.rotateVector(Vector3(0f, 0f, -1f))
        val length = kotlin.math.hypot(forward.x, forward.z)
        if (length < .25f) return
        val offset = if (useViewDirection) head.rotation.rotateVector(Vector3(0f, -.20f, -2.25f))
            else Vector3(forward.x / length * 2.25f, -.32f, forward.z / length * 2.25f)
        val center = root.convertPositionFrom(head.position + offset, null)
        faceEntrance(root, frame, door, center, head.position)
        entranceCenter = center
    }
    val gazePointer = rememberPlacementPointer(false, remember { RoomMotion() })
    var ready by remember { mutableStateOf(false) }
    var disposed by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            disposed = true
            ready = false
            transitionAnchor?.releaseScene()
            landingRoot?.releaseScene()
            landingRoot = null
        }
    }
    // Fixed world position; face the eye position without following the viewing direction.
    LaunchedEffect(landingRoot, entranceFrame, entranceDoor, entranceCenter) {
        val root = landingRoot ?: return@LaunchedEffect
        val frame = entranceFrame ?: return@LaunchedEffect
        val door = entranceDoor ?: return@LaunchedEffect
        val center = entranceCenter ?: return@LaunchedEffect
        while (true) withFrameNanos {
            tracking?.latestData?.hmdPose?.let { pose ->
                faceEntrance(root, frame, door, center, pose.position)
                val world = root.convertPositionTo(center, null)
                val delta = world - pose.position
                val forward = pose.rotation.rotateVector(Vector3(0f,0f,-1f))
                val distance = kotlin.math.sqrt(delta.x*delta.x + delta.y*delta.y + delta.z*delta.z)
                val facing = (delta.x*forward.x + delta.y*forward.y + delta.z*forward.z) / distance.coerceAtLeast(.001f)
                recoverDoor?.enabled = !entry.active && (facing < .65f || distance < .65f || distance > 4f)
            }
        }
    }
    LaunchedEffect(landingRoot, ready) {
        val root = landingRoot ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        val target = GazeTarget(root)
        try {
            while (true) withFrameNanos {
                target.update(gazePointer.gazeRay(), tracking?.latestData?.hmdPose, false, !entry.active)
            }
        } finally { target.dispose() }
    }
    val context = LocalContext.current
    val doorwayScale = .60f
    val buttonWidth = 240.dp
    val buttonWidthMeters = .72f
    val buttonScale = buttonWidthMeters / LocalPhysicalLengthConverter.current.dpToLength(buttonWidth, LengthUnit.Meters)
    var actionsAspect by remember { mutableFloatStateOf(136f / 240f) }
    // Anchor the top edge below the sill, even when the confirmation adds another row.
    val actionsCenterY = -.025f - (.08f + buttonWidthMeters * actionsAspect / 2) / doorwayScale
    LaunchedEffect(exitButton, actionsCenterY) {
        exitButton?.takeIf { it.valid }?.place(0f, actionsCenterY, .15f, buttonScale / doorwayScale)
    }
    LaunchedEffect(landingRoot) {
        val root = landingRoot ?: return@LaunchedEffect
        animateEntryCirrus(root, context)
    }
    var confirmingReset by remember { mutableStateOf(false) }
    fun enterDoor(): Boolean {
        if (!ready || disposed || confirmingReset) return false
        ready = false
        exitButton?.enabled = false
        scope.launch {
            delay(120)
            enter()
        }
        return true
    }
    val tapDoor = Modifier.pointerInput(Unit) {
        detectSpatialTapGesture(context, targetedToEntity = TargetEntity.any { it.tagged("entryDoor") != null && it.tagged("landingActions") == null }) {
            enterDoor()
        }
    }
    SpatialView(modifier = tapDoor, attachments = {
        AttachmentPanel("entryLoading") { EntranceLoading(entry) }
        AttachmentPanel("exitApp") {
            val button = Modifier.width(buttonWidth).heightIn(min = 64.dp)
            Column(modifier = Modifier.width(buttonWidth).onSizeChanged { size ->
                if (size.width > 0) actionsAspect = size.height.toFloat() / size.width
            }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (confirmingReset) {
                    Text("Erase your collection and room?", color = Color.White,
                        modifier = Modifier.background(Color(0xEE211D1A), RoundedCornerShape(12.dp)).padding(10.dp))
                    Button(onClick = {
                        if (ready && !disposed && confirmingReset) {
                            reset()
                            confirmingReset = false
                            enterDoor()
                        }
                    }, modifier = button) { Text("Reset and start over") }
                    Button(onClick = { confirmingReset = false }, modifier = button) { Text("Cancel") }
                } else {
                    Button(onClick = { if (ready && !disposed) confirmingReset = true }, modifier = button) { Text("Reset") }
                    Button(onClick = { exitBlindboxGame(context) }, modifier = button.semantics {
                        contentDescription = "Exit app, exit to PICO Home"
                    }) { Text("Exit app") }
                }
            }
        }
        AttachmentPanel("recoverDoor") {
            Button(onClick = { recenterDoor() }) { Text("Bring door here") }
        }
    }, initial = { content, panels ->
        if (disposed || landingRoot != null) return@SpatialView
        val initContext = currentCoroutineContext()
        val landing = Entity().apply { components.set(TransformComponent()) }
        landingRoot = landing
        try {
            content.addEntity(landing)
            val mask=Entity().apply { components.set(TransformComponent()) }
            content.addEntity(mask);transitionAnchor=mask
            panels.entity("recoverDoor")?.let {
                mask.addChild(it)
                it.place(0f, -.24f, -2.5f, buttonScale)
                it.enabled = false
                recoverDoor = it
            }
            panels.entity("entryLoading")?.let {
                mask.addChild(it);it.place(0f,0f,-1.2f,maskScale);it.enabled=false;transitionPanel=it
            }
            fun ownsLanding() = initContext.isActive && !disposed && landingRoot === landing && landing.valid
            if (!ownsLanding()) return@SpatialView
            // Receive ownership even if a native load completes after the landing is gone.
            withContext(NonCancellable) {
                val scene = Entity.loadSuspend("asset://atmosphere/landing.glb")
                if (!ownsLanding()) {
                    scene.releaseScene()
                    return@withContext
                }
                val frame = Entity().apply { components.set(TransformComponent()) }
                frame.place(0f, 0f, 0f, doorwayScale)
                landing.addChild(frame)
                frame.addChild(scene)
                // Some SDK backends flatten imported GLB nodes. In that case bind the hit
                // volume at precisely the authored slab instead of making the sky interactive.
                val door = scene.namedDescendant("Entry door") ?: Entity().apply {
                    components.set(TransformComponent())
                    place(0f, .86f, -4.12f)
                    frame.addChild(this)
                }
                entranceFrame = frame
                entranceDoor = door
                door.setName("entryDoor")
                door.makeTappable(Vector3(1.42f, 2.52f, .30f), 1.25f)
                door.components.set(AccessibilityComponent("Door 404", "Entrance").apply {
                    isAccessibilityElement = true
                })
                content.setAccessibilityActions(door, "landing.front-door") {
                    onClick("Enter room") { enterDoor() }
                }
                panels.entity("exitApp")?.let { button ->
                    button.setName("landingActions")
                    door.addChild(button)
                    button.place(0f, actionsCenterY, .15f, buttonScale / doorwayScale)
                    exitButton = button
                }
                val lamp = Entity().apply {
                    components.set(TransformComponent())
                    components.set(PointLightComponent(Color4(1f,.94f,.85f,1f),225f,4.5f))
                    place(-.85f,3.61f,-2.54f)
                }
                if (!frame.addChild(lamp)) lamp.releaseScene()
                // PICO can initially report its previous tracking origin until recenter completes.
                // Show the sky immediately, then anchor the door in this SpatialView's space.
                door.enabled = false
                val settleUntil = android.os.SystemClock.uptimeMillis() + 1100
                while (ownsLanding() && android.os.SystemClock.uptimeMillis() < settleUntil) delay(20)
                if (!ownsLanding()) return@withContext
                // Do not freeze an absent or near-vertical startup pose into the entrance anchor.
                while (ownsLanding()) {
                    val pose = tracking?.latestData?.hmdPose
                    val forward = pose?.rotation?.rotateVector(Vector3(0f,0f,-1f))
                    if (pose != null && forward != null && kotlin.math.hypot(forward.x,forward.z) > .65f) break
                    delay(40)
                }
                if (!ownsLanding()) return@withContext
                val head = tracking?.latestData?.hmdPose
                landing.alignView(LoftView(0f, 1.55f, 0f, 0f), head)
                recenterDoor(useViewDirection = false)
                door.enabled = true
                ready = true
            }
        } finally {
            if ((!ready || !initContext.isActive) && landingRoot === landing) {
                ready = false
                landingRoot = null
                landing.releaseScene()
            }
        }
    })
}

/** Billboard around a fixed center: head rotation never translates the door. */
private fun faceEntrance(root: Entity, frame: Entity, door: Entity,
                         center: Vector3, eyePosition: Vector3) {
    val transform = frame.components[TransformComponent::class.java] ?: return
    val eye = root.convertPositionFrom(eyePosition, null)
    val delta = eye - center
    val horizontal = kotlin.math.hypot(delta.x, delta.z)
    if (horizontal < .001f && kotlin.math.abs(delta.y) < .001f) return
    val yaw = Math.toDegrees(kotlin.math.atan2(delta.x, delta.z).toDouble()).toFloat()
    val pitch = -Math.toDegrees(kotlin.math.atan2(delta.y, horizontal).toDouble()).toFloat()
    transform.setEulerAngles(com.pico.spatial.core.math.EulerAngles(pitch, yaw, 0f))
    val current = door.convertPositionTo(Vector3(0f, 1.25f, 0f), root)
    transform.setPosition(transform.position + center - current)
}

private fun Entity.namedDescendant(name: String): Entity? {
    if (getName() == name) return this
    return getChildren().firstNotNullOfOrNull { it.namedDescendant(name) }
}

private val roomClockGlass = Color(0x33FFFFFF) // design-style: fixed-figma-color User-specified 20% white glass.
private val roomClockShape = RoundedCornerShape(1000.dp)

@Composable
internal fun GlassPill(label: String, music: RoomRecordPlayer? = null, onHome: (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
    val shadow = with(LocalDensity.current) {
        Shadow(Color.Black.copy(alpha = .68f), Offset(0f, 1.dp.toPx()), 2.dp.toPx())
    }
    Row(Modifier.clip(roomClockShape).background(roomClockGlass).drawWithCache {
        val sheen = Brush.verticalGradient(0f to Color.White.copy(alpha = .58f),
            .06f to Color.Transparent, .93f to Color.Transparent, 1f to Color.White.copy(alpha = .24f))
        onDrawBehind { drawRect(sheen) }
    }, verticalAlignment = Alignment.CenterVertically) {
        if (onHome != null) androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(com.jenn.blindboxworld.R.drawable.room_home),
            contentDescription = "Home — return to entrance",
            modifier = Modifier.clickable(role=Role.Button,onClick=onHome)
                .padding(start=18.dp,end=4.dp,top=10.dp,bottom=10.dp)
                .then(Modifier.width(28.dp)),
        )
        Text(label, modifier = Modifier
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 24.dp, vertical = 10.dp),
            style = PicoTheme.typography.titleMedium.copy(shadow = shadow), color = Color.White,
            fontWeight = FontWeight.SemiBold, fontSize = 23.sp, maxLines = 1)
        if (music?.hasStarted == true) {
            val action = if (music.isPlaying) "Pause music" else "Play music"
            Text(if (music.isPlaying) "Ⅱ" else "▶", modifier = Modifier
                .semantics { contentDescription = action }
                .clickable(role = Role.Button, onClickLabel = action) { music.toggle() }
                .padding(start = 8.dp, end = 22.dp, top = 10.dp, bottom = 10.dp),
                color = Color.White, fontWeight = FontWeight.Bold, fontSize = 23.sp)
        }
    }
}
