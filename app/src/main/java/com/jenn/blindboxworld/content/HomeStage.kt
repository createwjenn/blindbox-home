package com.jenn.blindboxworld.content

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.HapticFeedbackConstants
import com.jenn.blindboxworld.BuildConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.simulation.CollisionCastHitMode
import com.pico.spatial.core.ecs.simulation.CollisionGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import com.pico.spatial.ui.input.pointer.position3d
import com.pico.spatial.ui.foundation.gesture.detectSpatialPointerEvent
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialScaleGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.platform.HandController
import com.pico.spatial.ui.platform.HandControllerHapticType
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalHandControllerHaptic
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.atan2
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Flow: plinth (museum vitrine) → gachapon in the corner (coin starts blower → crank releases capsule)
 * → pick up + shake → opening at the machine → figure floats to the plinth and the vitrine closes over it.
 */
private enum class Room { PLINTH, MACHINE, OPENING, REVEAL, WORLD }
private enum class Step { COIN, CRANK, DROP, BOX }
private enum class Scene { HOME, WORLD }
private enum class RoomCard { WELCOME, CLOCK, ZOOM, STAND, PLACED, PLACING, ACCESSORIES, PICKER, MACHINE, SHOP, DECOR, CARRY, HIDDEN }
private val Room.scene get() = when (this) {
    Room.PLINTH, Room.MACHINE, Room.OPENING, Room.REVEAL -> Scene.HOME
    Room.WORLD -> Scene.WORLD
}

/* ---------- gachapon geometry (root-space) ---------- */

/** Rotates (x, z) about Y by [deg] (same convention as entity yaw: +Z turns toward +X). */
internal fun rotY(x: Float, z: Float, deg: Float): Pair<Float, Float> {
    val a = Math.toRadians(deg.toDouble()); val c = cos(a).toFloat(); val s = sin(a).toFloat()
    return Pair(x * c + z * s, -x * s + z * c)
}
private fun gLocal(x: Float, y: Float, z: Float): Vector3 { val (rx, rz) = rotY(x, z, GACHA_YAW); return Vector3(rx, y, rz) }
private fun gLocal(l: Local, dz: Float = 0f, dy: Float = 0f) = gLocal(l.x, l.y + dy, l.z + dz)
private fun dist(a: Vector3, b: Vector3) = kotlin.math.sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y) + (a.z - b.z) * (a.z - b.z))

/** Mutable scene handles (entity refs and per-frame gesture bookkeeping; not Compose state). */
private class Refs {
    var root: Entity? = null
    var box: Entity? = null
    var light: Entity? = null
    var island: Entity? = null
    var islandId: String? = null
    var figYaw = 0f
    var settled = true
    var vitrine: Entity? = null
    var standMount: Entity? = null
    var curtain: Entity? = null
    private val travelMutex = kotlinx.coroutines.sync.Mutex()
    suspend fun blackTravel(move: () -> Unit) {
        travelMutex.lock()
        val mask = curtain
        try {
            mask?.enabled = true
            for (f in 0..8) { mask?.setOpacity(f/8f); delay(20) }
            move()
            delay(40)
            for (f in 8 downTo 0) { mask?.setOpacity(f/8f); delay(20) }
        } finally { mask?.takeIf { it.valid }?.enabled = false; travelMutex.unlock() }
    }
    var presentationHead: Entity? = null
    var shopWindow: Entity? = null
    var machineMount: Entity? = null
    var prizePreparation: kotlinx.coroutines.Deferred<PrizePackage?>? = null
    var crankCue: Entity? = null
    var trayCue: Entity? = null
    var prizeGlow: Entity? = null
    var machine: Entity? = null
    var crank: Entity? = null
    var crankGlow: Entity? = null
    var slot: Entity? = null
    var chute: Entity? = null
    var coin: Entity? = null
    var stock: GlobeStock? = null
    var plus: Entity? = null
    val sparks = arrayOfNulls<Entity>(WORLD_PICKUPS)
    /** Root yaw: 0 at the plinth; turned + shifted so the machine stands in front of the player at the machine. */
    var rootYaw = 0f
    var rootAtMachine = false
    var holding = false
    var dropping = false
    var coinDrag = false
    var cox = 0f; var coy = 0f; var coz = 0f
    var crankAngle = 0f
    var ox = 0f; var oy = 0f; var oz = 0f
    var strokeX = 0f; var strokeY = 0f
    var dirX = 0; var dirY = 0
    var lastRev = 0L
    var lastRattle = 0L
    fun reset() {
        prizePreparation?.cancel()
        prizePreparation = null
        shopWindow = null
        curtain = null; presentationHead = null; machineMount = null; crankCue = null; trayCue = null; prizeGlow = null
        root = null; box = null; light = null; island = null; islandId = null; vitrine = null; standMount = null; machine = null
        crank = null; crankGlow = null; slot = null; chute = null; coin = null; stock = null; plus = null
        sparks.fill(null); holding = false; dropping = false; coinDrag = false; settled = true
        rootYaw = 0f; rootAtMachine = false; ox = 0f; oy = 0f; oz = 0f
    }
}

private const val LIGHT_MAX = 2600f
private val RarityWarm = Color4(1f, 0.72f, 0.38f, 1f)
internal val PanelBack = Color(0xD91E1916) // design-style: fixed-figma-color brown glass of the room status pill
internal val Cream = Color(0xFFFFF4E6) // design-style: fixed-figma-color cream lettering on the room action cards
internal val Gold = Color(0xFFFFD45C) // design-style: fixed-figma-color gold control accents in the room HUD

@Composable
internal fun HomeStage(hmd: HMDTrackingProvider?, entry: EntryLoad, discovery: RoomDiscovery, onExitDoor: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("blindbox", Context.MODE_PRIVATE).also(::restoreUnboxPoster)
    var introPage by androidx.compose.runtime.saveable.rememberSaveable {
        mutableIntStateOf(if (prefs.getBoolean("homeIntroCompleted", false)) -1 else 0)
    }
    val furnishing = remember(prefs) { RoomFurnishing(context,prefs) }
    val view = LocalView.current
    val density = LocalDensity.current
    val converter = LocalPhysicalLengthConverter.current
    val haptic = LocalHandControllerHaptic.current
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val sfx = remember { Sfx() }
    DisposableEffect(sfx) { onDispose { sfx.release() } }
    var returnView by remember { mutableStateOf(doorwayView) }

    val unboxedAt = remember { androidx.compose.runtime.mutableStateMapOf<String, Long>().apply {
        for (id in FIGURE_IDS) if (prefs.contains("unboxed.$id")) put(id, prefs.getLong("unboxed.$id", 0L))
    } }
    var owned by remember {
        mutableStateOf(ownedCharacters(prefs, BuildConfig.ALL_CHARACTERS_AVAILABLE))
    }
    var unlockedAccessories by remember { mutableStateOf(libraryUnlocks(
        prefs.getStringSet("accessories", emptySet()).orEmpty()
    )) }
    var equippedAccessories by remember { mutableStateOf(owned.associateWith { id ->
        wearableOutfit(prefs.getStringSet("outfit.$id", emptySet()).orEmpty(), unlockedAccessories)
    }) }

    fun saveAccessories(figureId: String, accessoryIds: Set<String>) {
        if (figureId !in owned) return
        val outfit = wearableOutfit(accessoryIds, unlockedAccessories)
        prefs.edit().putStringSet("outfit.$figureId", outfit).apply()
        equippedAccessories = equippedAccessories + (figureId to outfit)
    }
    var placements by remember { mutableStateOf(owned.mapNotNull { id ->
        RoomSpot.decode(prefs.getString("placement.$id", null))?.let { id to it }
    }.toMap()) }
    var inspecting by remember { mutableStateOf<String?>(null) }
    var placing by remember { mutableStateOf<String?>(null) }
    var stars by remember { mutableStateOf(prefs.getStringSet("stars", emptySet()).orEmpty().toSet()) }
    var coins by remember { mutableIntStateOf(prefs.getInt("coins", START_COINS)) }
    var lastDrawDay by remember(prefs) {
        mutableStateOf(prefs.getString("lastDrawDay", null) ?: legacyFigureDrawDay(unboxedAt.values)?.also { day ->
            prefs.edit().putString("lastDrawDay", day).apply()
        })
    }
    var freeDay by remember { mutableStateOf(prefs.getString("freeDay", "") ?: "") }
    var displayed by remember { mutableStateOf(
        prefs.getString("displayed", null)?.takeIf { it in owned && it !in placements }
            ?: FIGURE_IDS.firstOrNull { it in owned && it !in placements }
    ) }
    var room by remember { mutableStateOf(Room.PLINTH) }
    var pendingPrize by remember {
        mutableStateOf(DrawPrize.restore(prefs.getString("pendingPrize", null)))
    }
    var step by remember { mutableStateOf(when {
        pendingPrize == null -> Step.COIN
        prefs.getBoolean("prizeReleased", false) -> Step.BOX
        else -> Step.CRANK
    }) }
    var holdingUi by remember { mutableStateOf(false) }
    var figure by remember { mutableStateOf(displayed ?: FIGURE_IDS.first()) }
    var paintingWins by remember { mutableStateOf(prefs.getStringSet("worldPaintingWins", emptySet()).orEmpty().toSet()) }
    var worldPaintings by remember { mutableStateOf(prefs.getStringSet("worldPaintings", emptySet()).orEmpty().toSet()) }
    val round = remember { WorldRound() }
    var roundId by remember { mutableIntStateOf(0) }
    var caught by remember { mutableStateOf(emptySet<Int>()) }
    var lastAccessoryMessage by remember { mutableStateOf<String?>(null) }
    var plusText by remember { mutableStateOf("+1 coin") }
    val meter: MutableFloatState = remember { mutableFloatStateOf(0f) }
    val refs = remember { Refs() }
    val roomMotion = remember { RoomMotion() }
    var reducedMotion by remember { mutableStateOf(prefs.getBoolean("fadeTeleport", false)) }
    val ownedIds by rememberUpdatedState(remember(owned) { FIGURE_IDS.filter { it in owned } })
    val roomNow by rememberUpdatedState(room)
    val stepNow by rememberUpdatedState(step)
    val coinsNow by rememberUpdatedState(coins)
    var today by remember { mutableStateOf(LocalDate.now().toString()) }
    LaunchedEffect(room) {
        while (true) {
            today = LocalDate.now().toString()
            if (room != Room.MACHINE) break
            delay(1000)
        }
    }
    val firstCharacterPending = owned.isEmpty()
    val dailyUsed = !firstCharacterPending && lastDrawDay == today
    val freeCoinReady = coins == 0 && (firstCharacterPending || freeDay != today)

    var openingBackdrop by remember { mutableStateOf(false) }

    fun machinePoint(local: Local): Vector3 {
        val at = furnishing.visualSpot("machine")
        val p = gLocal(local)
        return Vector3(at.x + p.x, at.y + p.y, at.z + p.z)
    }

    fun meters(px: Float) = with(density) { converter.dpToLength(px.toDp(), LengthUnit.Meters) }

    fun buzz(strong: Boolean = false) {
        view.performHapticFeedback(if (strong) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CLOCK_TICK)
        runCatching {
            val type = if (strong) HandControllerHapticType.Press else HandControllerHapticType.Step
            haptic.feedback(type, HandController.Right)
            if (strong) haptic.feedback(type, HandController.Left)
        }
    }

    fun setCoins(n: Int) { coins = n; prefs.edit().putInt("coins", n).apply() }

    fun awardWorldCoins(amount: Int) {
        setCoins(coins + amount)
    }

    /** World-space "+1 coin" that floats up and fades where the panel layout put it. */
    fun showPlus(text: String = "+1 coin") {
        plusText = text
        val p = refs.plus ?: return
        val base = p.pos(); val yaw = p.yawDeg()
        scope.launch {
            p.enabled = true
            tween(1.4f) { t -> p.place(base.x, base.y + 0.18f * easeOut(t), base.z, 1.0f, yaw = yaw); p.setOpacity(if (t < .7f) 1f else (1f - t) / .3f) }
            p.enabled = false
            p.place(base.x, base.y, base.z, 1.0f, yaw = yaw)
        }
    }

    /** Converts a world-space drag delta to root space (the root is yawed while at the machine). */
    fun toRoot(dx: Float, dz: Float) = rotY(dx, dz, -refs.rootYaw)

    fun setRootView(atMachine: Boolean) {
        val root = refs.root ?: return
        refs.rootAtMachine = atMachine
        val pose = hmd?.latestData?.hmdPose
        // Stand on the machine's viewing side, where the whole globe and its card fit.
        val target = if (atMachine) stationView(furnishing.spot("machine"), true) else stationView(furnishing.spot("stand"), false)
        refs.rootYaw = root.alignView(target, pose)
    }

    fun boxCenter(): Vector3 = refs.box?.let { b -> val p = b.pos(); Vector3(p.x, p.y + BOX_GLB_HEIGHT * b.scaleF() * .5f, p.z) }
        ?: gLocal(TRAY_REST, dy = .1f)

    fun moveBox(x: Float, y: Float, z: Float, scale: Float = TRAY_BOX_SCALE, yaw: Float = 0f, roll: Float = 0f) {
        refs.box?.place(x, y, z, scale, yaw = GACHA_YAW + yaw, roll = roll)
        refs.light?.place(x, y + BOX_GLB_HEIGHT * scale * .5f, z)
    }

    fun spawnCoin() {
        val coin = refs.coin ?: return
        if (step != Step.COIN) return // The insertion animation owns it until it disappears into the slot.
        if (room != Room.MACHINE || coins <= 0 || (owned.isNotEmpty() && lastDrawDay == LocalDate.now().toString())) { coin.enabled = false; return }
        if (coin.enabled) return
        refs.cox = 0f; refs.coy = 0f; refs.coz = 0f
        coin.enabled = true
        val p = gLocal(COIN_SLOT, dz = .15f)
        coin.place(p.x, p.y, p.z, 1.6f, yaw = GACHA_YAW, pitch = 90f)
        sfx.play(coin, "coin_spawn", 0.7f)
    }

    /** Short fade, then the scene moves so the machine (or the plinth) is in front of you; the head never moves. */
    fun travel(toMachine: Boolean) {
        roomMotion.cancelWalk()
        scope.launch {
            val root = refs.root ?: return@launch
            if (toMachine || refs.rootAtMachine) {
                sfx.play(root, "whoosh", 0.5f)
                refs.blackTravel { setRootView(toMachine) }
            }
            room = if (toMachine) Room.MACHINE else if (roomNow == Room.MACHINE) Room.PLINTH else roomNow
            if (toMachine) spawnCoin()
        }
    }

    /** Whoosh + fade the current scene out, then switch scene. */
    fun go(next: Room, world: String? = null, before: () -> Unit = {}) {
        roomMotion.cancelWalk()
        scope.launch {
            val root = refs.root
            if (root != null && next.scene != roomNow.scene) {
                if (roomNow.scene == Scene.HOME) hmd?.latestData?.hmdPose?.let { head ->
                    val p = root.convertPositionFrom(head.position, null)
                    returnView = LoftView(p.x, doorwayView.y, p.z, head.headingDegrees() - refs.rootYaw)
                }
                sfx.play(root, "whoosh", 0.7f)
                for (f in 10 downTo 0) { root.setOpacity(f / 10f); delay(22) }
            }
            if (world != null) entry.begin(world)
            before()
            room = next
        }
    }

    fun grantFreeCoin() {
        val today = LocalDate.now().toString()
        if (step != Step.COIN || coins > 0 || (owned.isNotEmpty() && (freeDay == today || lastDrawDay == today))) return
        freeDay = today
        coins += 1
        prefs.edit().putString("freeDay", today).putInt("coins", coins).apply()
        refs.slot?.let { sfx.play(it, "coin_spawn") }
        buzz(strong = true)
        showPlus("+1 free coin")
    }

    fun payForDraw(exchange: Boolean) {
        if (room != Room.MACHINE || step != Step.COIN) return
        val slot = refs.slot ?: return
        if (refs.stock == null) return
        val day = LocalDate.now().toString()
        val cost = drawCost(lastDrawDay, day, exchange, coins, hasCharacter = owned.isNotEmpty())
        if (cost == null) { sfx.play(slot, "no_coin"); buzz(); return }
        val prize = DrawPrize.pick(owned, unlockedAccessories)
        pendingPrize = prize
        lastAccessoryMessage = null
        coins -= cost
        lastDrawDay = day
        prefs.edit().putInt("coins", coins).putString("lastDrawDay", day).putString("pendingPrize", prize.saveKey)
            .putBoolean("prizeReleased", false).apply()
        step = Step.CRANK
        val coin = refs.coin
        scope.launch {
            if (coin != null && coin.enabled) {
                val a = coin.pos(); val b = gLocal(COIN_SLOT, dz = .01f)
                tween(0.35f) { t ->
                    val e = easeInOut(t)
                    coin.place(a.x + (b.x - a.x) * e, a.y + (b.y - a.y) * e + sin(t * 3.14f) * .03f, a.z + (b.z - a.z) * e,
                        1.6f * (1f - .5f * t), yaw = GACHA_YAW + 90f * e, pitch = 90f)
                }
                coin.enabled = false
            }
            sfx.play(slot, "coin_insert")
            buzz(strong = true)
        }
    }

    fun insertCoin() = payForDraw(exchange = false)

    fun placeCrank() { val p = gLocal(CRANK_AXLE); refs.crank?.place(p.x, p.y, p.z, yaw = GACHA_YAW, roll = Math.toDegrees(refs.crankAngle.toDouble()).toFloat()) }

    fun startDraw() {
        if (step != Step.CRANK) return
        step = Step.DROP
        prefs.edit().putBoolean("prizeReleased", true).apply()
        buzz(strong = true)
    }

    suspend fun mountPrize(): Entity {
        val prize = checkNotNull(pendingPrize)
        val shell = when (prize) {
            // The authored root centres the box; the tray holder places its mesh from the feet.
            is DrawPrize.Figure -> Entity.loadSuspend("asset://box.glb").apply { place(0f,0f,0f) }
            is DrawPrize.Wearable -> Entity.loadSuspend("asset://props/${prize.shell}.glb").apply { place(0f,.49f,0f,.47f) }
        }
        val holder = Entity().apply {
            components.set(TransformComponent())
            setName("box")
            makeTappable(Vector3(.98f, .98f, .98f), .49f)
            addChild(shell)
            sfx.makeObjectSource(this)
        }
        refs.machineMount!!.addChild(holder)
        refs.box = holder
        refs.prizePreparation?.cancel()
        refs.prizePreparation = scope.async {
            try { preparePrizePackage(holder, prize) }
            catch (failure: com.pico.spatial.core.ecs.resource.ResourceLoadingException) {
                Log.w("BlindboxGacha", "Preload deferred until opening", failure)
                null
            }
        }
        return holder
    }

    fun stopCrank() {
        if (room != Room.MACHINE || step != Step.CRANK) return
        refs.crank?.let { sfx.play(it, "crank_click") }
        startDraw()
    }

    /** Lifts or lowers the glass vitrine over the plinth. */
    suspend fun vitrine(up: Boolean, seconds: Float = 0.9f) {
        val v = refs.vitrine ?: return
        sfx.play(v, "vitrine_slide", 0.8f)
        val from = v.pos().y; val to = ISLAND_Y + if (up) VITRINE_LIFT else 0f
        tween(seconds) { t -> v.place(0f, from + (to - from) * easeInOut(t), ISLAND_Z) }
    }

    suspend fun frameStandForReward(root: Entity, stand: RoomSpot, reward: Entity) {
        refs.rootAtMachine = false
        roomMotion.cancelWalk()
        sfx.play(reward, "whoosh", 0.56f)
        if (reducedMotion) {
            refs.blackTravel { refs.rootYaw = root.alignView(stationView(stand, false), hmd?.latestData?.hmdPose) }
        } else frameCollectibleStand(root, stand, refs.rootYaw, hmd?.latestData?.hmdPose) { refs.rootYaw = it }
    }

    suspend fun displayFigure(fig: Entity, id: String) {
        val root = checkNotNull(refs.root)
        val stand = furnishing.spot("stand")
        val foot = Vector3(stand.x, stand.y + EXHIBIT_FOOT_Y, stand.z)
        val previous = refs.island
        val previousId = displayed
        val previousPlacement = placements[id]
        var landed = false
        refs.settled = false
        try {
            frameStandForReward(root, stand, fig)
            Log.i("BlindboxGacha", "Stand framed for $id")
            vitrine(true, 0.52f)
            flyFigureToStand(root, fig, foot, previous)
            previous?.releaseScene()
            refs.island = fig
            refs.islandId = id
            refs.figYaw = 0f

            val timestamp = System.currentTimeMillis()
            owned = owned + id
            unboxedAt[id] = timestamp
            val collected = prefs.getStringSet("figures", emptySet()).orEmpty() + id
            val editor = prefs.edit().putStringSet("figures", collected).putLong("unboxed.$id", timestamp)
                .putString("displayed", id).remove("placement.$id").remove("pendingPrize").remove("prizeReleased")
            if (previousId != null && previousPlacement != null && previousId != id) {
                editor.putString("placement.$previousId", previousPlacement.encode())
            }
            editor.apply()
            placements = placements.switchDisplay(previousId, id)
            displayed = id
            pendingPrize = null
            landed = true
            Log.i("BlindboxGacha", "Landed $id on display, replacing ${previousId ?: "empty stand"}")

            val burst = Confetti(infoOf(id).rarity.color, 14, Vector3.ZERO)
            burst.root.place(foot.x, foot.y + 0.025f, foot.z, 0.56f)
            root.addChild(burst.root)
            try {
                sfx.play(fig, "spark_catch", 0.48f)
                buzz()
                kotlinx.coroutines.coroutineScope {
                    launch { burst.play(0.78f) }
                    vitrine(false, 0.86f)
                }
            } finally {
                burst.root.releaseScene()
            }
        } finally {
            if (!landed) {
                fig.releaseScene()
                if (previous?.valid == true && root.valid) {
                    previous.place(foot.x, foot.y, foot.z, BOX_SCALE, yaw = refs.figYaw)
                }
            }
            refs.settled = true
        }
    }

    suspend fun openingSequence(prize: DrawPrize) {
        val box = refs.box ?: return
        val root = refs.root ?: return
        val head = refs.presentationHead ?: return
        fun retainDraw(failure: com.pico.spatial.core.ecs.resource.ResourceLoadingException) {
            box.enabled = true
            box.components.get(AccessibilityComponent::class.java)?.value = "Ready to open"
            room = Room.MACHINE
            Log.e("BlindboxGacha", "Could not open the package; its paid draw is retained", failure)
        }
        val fig = try {
            when (prize) {
                is DrawPrize.Figure -> loadDressedFigure(prize.id, equippedAccessories[prize.id].orEmpty())
                is DrawPrize.Wearable -> loadProp("asset://${prize.item.modelPath}")
            }
        } catch (failure: com.pico.spatial.core.ecs.resource.ResourceLoadingException) {
            retainDraw(failure)
            return
        }
        try {
            val prepared = refs.prizePreparation?.await() ?: preparePrizePackage(box, prize)
            box.enabled = false
            openingBackdrop = true
            presentPrize(head, prize, prepared, fig, sfx, pulse = { buzz(strong = true) }) { _, reward ->
                carryRevealedFigure(head, reward)
            }
        } catch (failure: com.pico.spatial.core.ecs.resource.ResourceLoadingException) {
            fig.releaseScene()
            retainDraw(failure)
            return
        } finally {
            openingBackdrop = false
        }
        box.releaseScene()
        refs.box = null
        refs.prizePreparation = null
        meter.floatValue = 0f
        val editor = prefs.edit().remove("pendingPrize").remove("prizeReleased")
        if (prize is DrawPrize.Wearable) {
            val stand = furnishing.spot("stand")
            try {
                frameStandForReward(root, stand, fig)
                vitrine(true, .52f)
                carryRevealedFigure(root, fig)
                // Land just in front of the resident figure, then sink through the plinth top.
                flyAccessoryToStand(fig, Vector3(stand.x, stand.y + EXHIBIT_FOOT_Y - .08f, stand.z + .13f), sfx)
                vitrine(false, .86f)
            } finally {
                fig.releaseScene()
            }
            lastAccessoryMessage = if (prize.item.id in unlockedAccessories) "${prize.item.name} · Already in collection"
                else "${prize.item.name} unlocked"
            unlockedAccessories = unlockedAccessories + prize.item.id
            editor.putStringSet("accessories", unlockedAccessories).apply()
            buzz()
            pendingPrize = null
            step = Step.COIN
            room = Room.REVEAL
            return
        }
        displayFigure(fig, (prize as DrawPrize.Figure).id)
        step = Step.COIN
        room = Room.REVEAL
    }

    fun openBox() {
        if (room != Room.MACHINE || step != Step.BOX || refs.box == null) return
        val prize = pendingPrize ?: return
        if (prize is DrawPrize.Figure) figure = prize.id
        refs.holding = false; holdingUi = false
        room = Room.OPENING
        refs.box?.components?.get(AccessibilityComponent::class.java)?.value = "Opening"
        scope.launch { openingSequence(prize) }
    }

    fun registerDispensedPrize(content: SpatialViewContent, parcel: Entity) {
        val kind = if (pendingPrize is DrawPrize.Figure) "Slop blind box" else "Accessory capsule"
        parcel.components.set(AccessibilityComponent("Dispensed prize", "$kind, ready to open").apply { isAccessibilityElement = true })
        content.setAccessibilityActions(parcel, "machine.tray-object") {
            onClick("Tap to open") {
                if (step != Step.BOX || room != Room.MACHINE || refs.box != parcel) false
                else { openBox(); true }
            }
        }
    }

    fun holdPoint() = gLocal(0f, 1.1f, 0.55f)

    fun dropBox() {
        val box = refs.box ?: return
        scope.launch {
            refs.dropping = true
            try {
                val p = box.pos(); val b = gLocal(TRAY_REST)
                val frames = 14
                for (f in 1..frames) {
                    if (refs.holding || roomNow != Room.MACHINE) return@launch
                    val t = f / frames.toFloat()
                    moveBox(p.x + (b.x - p.x) * t, p.y + (b.y - p.y) * t * t, p.z + (b.z - p.z) * t)
                    delay(22)
                }
                sfx.play(box, "rattle_${(1..3).random()}", 0.5f)
                buzz()
                for (f in 0..6) { moveBox(b.x, b.y + sin(f / 6f * 3.14f) * 0.015f, b.z); delay(22) }
                refs.ox = 0f; refs.oy = 0f; refs.oz = 0f
            } finally { refs.dropping = false }
        }
    }

    fun onShakeReversal(speed: Float) {
        val box = refs.box ?: return
        val now = SystemClock.uptimeMillis()
        meter.floatValue = (meter.floatValue + (speed / 1.6f).coerceIn(0.06f, 0.2f)).coerceAtMost(1f)
        if (now - refs.lastRattle > 85) {
            refs.lastRattle = now
            sfx.play(box, "rattle_${(1..3).random()}", (0.5f + speed / 3f).coerceAtMost(1f))
            buzz()
        }
        if (meter.floatValue >= 1f) openBox()
    }

    fun catchSpark(i: Int, actor: Entity) {
        if (room != Room.WORLD || round.phase != RoundPhase.PLAYING || i in caught) return
        caught = caught + i
        buzz(strong = caught.size == WORLD_PICKUPS)
        sfx.playWorldPickup(actor)
        refs.sparks[i]?.enabled = false
        if (caught.size == WORLD_PICKUPS && WorldVerification.active) {
            round.stop(RoundPhase.FINISHED)
            round.preview = true
            Log.i("WorldVerification", "complete $figure contacts=${caught.size}")
            return
        }
        if (caught.size == WORLD_PICKUPS) {
            stars = stars + figure; prefs.edit().putStringSet("stars", stars).apply()
            round.stop(RoundPhase.FINISHED)
            awardWorldCoins(round.reward())
            if (earnsPainting(round.elapsed) && figure !in paintingWins) {
                paintingWins = paintingWins + figure
                prefs.edit().putStringSet("worldPaintingWins", paintingWins).apply()
            }
        }
    }

    var inFurnitureShop by remember { mutableStateOf(false) }
    var enteringShop by remember { mutableStateOf(false) }
    val scene = room.scene
    val recordMusic = rememberRoomRecordPlayer(playingInRoom = scene == Scene.HOME && !inFurnitureShop)
    val sky = rememberLoftSky(scene != Scene.WORLD)
    val latestSky by rememberUpdatedState(sky)
    val movingItem by rememberUpdatedState(placing != null || furnishing.carrying != null)
    val placementPointer = rememberPlacementPointer(placing != null, roomMotion)
    if (inFurnitureShop) {
        FurnitureShowroom(hmd, placementPointer, furnishing, coins, onLeave = {
            enteringShop = false
            entry.begin()
            inFurnitureShop = false
        }, onChoose = { id, purchase ->
            if (purchase) furnishing.purchaseCopy(id, coins) { coins = it }
            else furnishing.buyOrCarry(id, coins) { coins = it }
            furnishing.carrying != null
        })
        return
    }
    key(scene, if (scene == Scene.WORLD) figure else null) {
        var welcomeHeightToWidth by remember { mutableFloatStateOf(1f) }
        val exhibit = displayed
        val placedModels = remember { mutableMapOf<String, Entity>() }
        // The tiled performance renderer has a different GPU budget than the
        // experimental single-draw beach. Track failures per renderer.
        val meshFolder = when (figure) {
            "strawberlina" -> "dream-house"
            "tralalero-tralala" -> "temple"
            "ballerina-capuccina" -> "foyer"
            "tung-tung-tung" -> "villa"
            "niu-lai" -> "valley"
            "chill-guy" -> "meadow"
            "secret-capybara-toilet" -> "garden-pond"
            else -> null
        }
        val scanProfile = when (figure) {
            "bananito" -> "bananito-original-spz"
            else -> meshFolder?.let { "$figure-$it-mesh" } ?: figure
        }
        val loadMarker = "loadingOriginalWorld/$scanProfile"
        var markedWorldLoad by remember { mutableStateOf(false) }
        var sceneDisposed by remember { mutableStateOf(false) }
        var ownedScene by remember { mutableStateOf<Entity?>(null) }
        var card by remember { mutableStateOf(if (introPage >= 0) RoomCard.WELCOME else RoomCard.CLOCK) }
        var wardrobeId by remember { mutableStateOf<String?>(null) }
        var draftOutfit by remember { mutableStateOf(emptySet<String>()) }
        var pickerPage by remember { mutableIntStateOf(-1) }
        var zoomMenu by remember { mutableStateOf(false) }
        var roomContent by remember { mutableStateOf<SpatialViewContent?>(null) }
        var floorTarget by remember { mutableStateOf<Entity?>(null) }
        var panelContact by remember { mutableStateOf<FloorPoint?>(null) }
        var floorHoverPanel by remember { mutableStateOf<Entity?>(null) }
        var lastHoverEvent by remember { mutableStateOf(0L) }
        var mouseInside by remember { mutableStateOf(false) }
        var mouseAim by remember { mutableStateOf<Vector3?>(null) }
        var destinationMarker by remember { mutableStateOf<Entity?>(null) }
        var roomForeground by remember { mutableStateOf<RoomHudForeground?>(null) }
        val hudOccluders by remember { androidx.compose.runtime.derivedStateOf {
            if (scene == Scene.HOME) roomHudOccluders(furnishing, placements.values) else emptyList()
        } }
        var roomPads by remember { mutableStateOf<Entity?>(null) }
        var roomPanel by remember { mutableStateOf<Entity?>(null) }
        val menuPointerHeld = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
        var figureTarget by remember { mutableStateOf<RoomSpot?>(null) }
        // A pressed desktop pointer supplies its own hit coordinates until the drag ends.
        var dragPoint by remember { mutableStateOf<Vector3?>(null) }
        var hoverPoint by remember(placing, furnishing.carrying) { mutableStateOf<Vector3?>(null) }
        var shownPlacement by remember(placing, furnishing.carrying) { mutableStateOf<RoomSpot?>(null) }
        var placePanel by remember { mutableStateOf<Entity?>(null) }
        val figureFootprint = remember { Furnishing("figure-preview", "", .12f, SHELF_FIGURE_HEIGHT, .12f, tabletop = true) }
        fun aimPlacement(pointInView: Vector3? = null) {
            if (placing == null || shownPlacement != null) return
            val root = refs.root ?: return
            val head = hmd?.latestData?.hmdPose ?: return
            val gaze = placementPointer.gazeRay()
            val (origin, direction) = gaze ?: placementPointer.ray(head)
            val eye = root.convertPositionFrom(origin, null)
            val point = if (gaze == null && pointInView != null) {
                roomContent?.localHitPosition(pointInView, root) ?: return
            } else root.convertPositionFrom(origin + direction, null)
            val panel = roomPanel
            if (panel != null && panel.enabled && (card == RoomCard.CARRY || card == RoomCard.PLACING)) {
                // Looking at placement controls keeps the preview still.
                val start = panel.convertPositionFrom(origin, null)
                val end = panel.convertPositionFrom(point, root)
                val dz = end.z - start.z
                if (abs(dz) > .0001f) {
                    val t = -start.z / dz
                    val halfWidth = converter.dpToLength(160.dp, LengthUnit.Meters)
                    val halfHeight = converter.dpToLength(130.dp, LengthUnit.Meters)
                    if (t > 0f && abs(start.x + t * (end.x - start.x)) <= halfWidth &&
                        abs(start.y + t * (end.y - start.y)) <= halfHeight) return
                }
            }
            val ray = point - eye
            val localEye = RoomSpot(eye.x, eye.y, eye.z)
            if (placing != null) {
                figureTarget = supportingPose(localEye, ray.x, ray.y, ray.z, furnishing.surfaces())?.takeIf { candidate ->
                    furnishing.fitsAt(figureFootprint, candidate, null) &&
                        placements.none { (id, spot) -> id != placing && abs(spot.x - candidate.at.x) < .12f &&
                            abs(spot.z - candidate.at.z) < .12f && abs(spot.y - candidate.at.y) < SHELF_FIGURE_HEIGHT }
                }?.at
            }
            val at = figureTarget ?: return
            val end = root.convertPositionTo(Vector3(at.x, at.y, at.z), null)
            val line = end - origin
            if (line.length() > .06f) {
                val held = furnishing.carrying
                val supports = furnishing.surfaces()
                val obstacle = root.scene?.rayCast(origin, line.normalize(), line.length() - .045f,
                    CollisionCastHitMode.ALL, CollisionGroup(CollisionGroup.COLLISION_GROUP_ALL))?.results?.any { hit ->
                    val decor = hit.entity.tagged("decor:")?.getName()?.removePrefix("decor:")
                    val placed = hit.entity.tagged("placed:")?.getName()?.removePrefix("placed:")
                    val ridesWithFurniture = held != null && placed?.let(placements::get)?.let { spot ->
                        supports.any { it.id == held && spot.x in it.x && spot.z in it.z && abs(spot.y-it.y) < .03f }
                    } == true
                    val floorCovering = decor == "wool-rug" || furnishing.pieces[decor]?.category == "rug"
                    (decor != null && decor != held && !(held != null && furnishing.pose(decor).support == held) &&
                        !(floorCovering && at.y < .04f) && decor != furnishing.target?.pose?.support &&
                        !(placing != null && furnishing.surfaces().any { it.id == decor && abs(it.y-at.y)<.015f && at.x in it.x && at.z in it.z })) ||
                        (placed != null && placed != placing && !ridesWithFurniture)
                } == true
                if (obstacle) {
                    figureTarget = null
                    furnishing.clearAim()
                    return
                }
            }
        }
        var dismissedAt by remember { mutableStateOf<FloorPoint?>(null) }
        var hudRestoreUntil by remember { mutableStateOf(0L) }
        val decorBounds = remember { mutableMapOf<String,DecorBounds>() }
        var hoveredDecor by remember { mutableStateOf<String?>(null) }
        var pendingDecor by remember { mutableStateOf<Pair<String,FloorPoint>?>(null) }
        var shopArrival by remember { mutableStateOf<FloorPoint?>(null) }
        fun openObjectActions(id: String) {
            discovery.visit(id)
            if (id.startsWith("placed:")) {
                inspecting = id.substringAfter(':')
            } else if (id == "machine") {
                furnishing.selected = null
                room = Room.MACHINE
                spawnCoin()
            } else {
                if (room == Room.MACHINE) room = Room.PLINTH
                furnishing.selected = id
            }
        }

        var replacementHint by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(furnishing.carrying) { replacementHint = null }
        fun selectDecor(id: String): Boolean {
            if (roomNow == Room.OPENING || placing != null || furnishing.shopOpen || wardrobeId != null || pickerPage >= 0) return false
            if (id !in furnishing.placedIds) return false
            if (introPage >= 0 || entry.active || scene != Scene.HOME || holdingUi || refs.coinDrag) return false
            if (furnishing.carrying != null) {
                val chosen = furnishing.chooseReplacement(id, placements.values)
                if (chosen) {
                    replacementHint = null
                    buzz()
                } else if (furnishing.carrying !in furnishing.placedIds) {
                    replacementHint = "Choose a matching piece with enough clear space."
                }
                return chosen
            }
            val isArtwork = furnishing.pieces.getValue(id).swappableArt
            val view = if (id in roomStations) {
                shortcutView(id, furnishing.pose(id))
            } else {
                val root = refs.root ?: return false
                val head = hmd?.latestData?.hmdPose ?: return false
                val local = root.convertPositionFrom(head.position,null)
                val eye = RoomSpot(local.x,local.y,local.z)
                if (id !in decorBounds) return false
                val piece = furnishing.pieces.getValue(id)
                val pose = furnishing.pose(id)
                decorBounds.getValue(id).viewingSpot(eye,pose,pose.yaw-piece.baseYaw,piece.wall) { point, center ->
                    val start = root.convertPositionTo(Vector3(point.x,eye.y,point.z),null)
                    val end = root.convertPositionTo(Vector3(center.x,center.y,center.z),null)
                    val ray = end-start
                    if (isArtwork) {
                        val blocked = root.scene?.rayCast(start, ray.normalize(), (ray.length()-.04f).coerceAtLeast(.01f),
                            CollisionCastHitMode.ALL, CollisionGroup(CollisionGroup.COLLISION_GROUP_ALL))?.results.orEmpty().any { hit ->
                            val decor = hit.entity.tagged("decor:")?.getName()?.removePrefix("decor:")
                            decor != null && decor != id && decor in furnishing.placedIds
                        }
                        return@viewingSpot !blocked
                    }
                    val obstacle = root.scene?.rayCast(start,ray.normalize(),ray.length(),CollisionCastHitMode.NEAREST,
                        CollisionGroup(CollisionGroup.COLLISION_GROUP_ALL))?.results?.firstOrNull()?.entity
                    obstacle == null || obstacle.tagged("decor:")?.getName() == "decor:$id"
                }
            }
            pendingDecor = null
            furnishing.selected = null
            hoveredDecor = null
            shopArrival = null
            if (view == null && isArtwork) return false
            val camera = view ?: roomMotion.position?.let { from ->
                val target = furnishing.spot(id)
                val yaw = Math.toDegrees(atan2(from.x-target.x,from.z-target.z).toDouble()).toFloat()
                LoftView(from.x,0f,from.z,yaw)
            }
            if (camera != null && roomMotion.walkTo(camera.x,camera.z,camera.heading, if (isArtwork) furnishing.spot(id) else null)) {
                pendingDecor = id to FloorPoint(camera.x,camera.z)
            } else {
                roomMotion.cancelWalk()
                if (isArtwork) return false
                openObjectActions(id)
            }
            if (id != "machine" && room == Room.MACHINE) room = Room.PLINTH
            inspecting=null; zoomMenu=false; dismissedAt=null
            buzz()
            return true
        }
        fun finishDecor() {
            val id=furnishing.carrying ?: return
            val supported=furnishing.surfaces().filter { it.id==id }
            var shifts=emptyMap<String,RoomSpot>()
            val start = furnishing.pose(id)
            val destination = furnishing.target?.pose ?: return
            val placed=furnishing.putDown { edit,_,_ ->
                shifts=placements.filterValues { p -> supported.any { p.x in it.x && p.z in it.z && abs(p.y-it.y)<.03f } }
                    .mapValues { (_,p) -> start.carryPoint(p,destination) }
                shifts.forEach { (k,v)->edit.putString("placement.$k",v.encode()) }
            }
            if(!placed) return
            if(shifts.isNotEmpty()) placements=placements+shifts
            buzz()
        }

        var carryMenuAspect by remember { mutableFloatStateOf(1.4f) }
        val rotationPanels = remember { mutableMapOf<Pair<Int,Int>,Entity>() }
        val optionPanels = remember { mutableMapOf<Int,Entity>() }
        val options by rememberUpdatedState(remember(furnishing.carrying, furnishing.quarterTurns, furnishing.saved, placements) {
            furnishing.carrying?.let { furnishing.placementOptions(it, placements.values) }.orEmpty()
        })
        // An existing piece has one set of handles. An unplaced purchase has a pair at each outline.
        val rotationSites by rememberUpdatedState(remember(furnishing.carrying, furnishing.replacement,
            furnishing.saved, furnishing.quarterTurns, options) {
            val id = furnishing.carrying
            val item = furnishing.pieces[id]
            val anchor = furnishing.replacement ?: id?.takeIf { it in furnishing.placedIds }
            when {
                item == null -> emptyList()
                anchor != null -> listOf(furnishing.oriented(item,furnishing.pose(anchor)))
                options.isNotEmpty() -> options
                else -> listOf(DecorPose(CornerShop.at))
            }
        })
        val chooseOption by rememberUpdatedState<(Int) -> Boolean> { index ->
            val id = furnishing.carrying
            val pose = options.getOrNull(index)
            if (id != null && pose != null && furnishing.selectOption(id,pose,placements.values)) {
                finishDecor()
                furnishing.carrying == null
            } else false
        }
        val currentSpot = furnishing.replacement?.let { furnishing.replacementPose(it,placements.values) }
            ?: furnishing.inPlacePose(placements.values)
        val chooseFurnitureSpot by rememberUpdatedState<(Int) -> Boolean> { index ->
            when {
                index != 3 -> chooseOption(index)
                furnishing.replacement != null -> furnishing.confirmReplacement(placements.values).also { if (it) buzz() }
                furnishing.selectInPlace(placements.values) -> { finishDecor(); furnishing.carrying == null }
                else -> false
            }
        }
        var resetBlocked by remember { mutableStateOf<String?>(null) }
        fun resetDecor(id: String) {
            if (furnishing.prepareReset(id)) { finishDecor(); resetBlocked = null }
            else resetBlocked = id
        }

        fun modalOpen() = introPage >= 0 || wardrobeId != null || pickerPage >= 0 || furnishing.shopOpen
        fun canNavigate() = !entry.active && scene == Scene.HOME && !modalOpen() && roomNow != Room.OPENING &&
            !holdingUi && !refs.coinDrag

        var floorGuide by remember { mutableStateOf<FloorGuide?>(null) }
        var shopHit by remember { mutableStateOf<Entity?>(null) }
        val roomSigns = remember { mutableListOf<RoomSign>() }
        var bankSign by remember { mutableStateOf<RoomSign?>(null) }
        var emptyStandMark by remember { mutableStateOf<Entity?>(null) }
        var standSign by remember { mutableStateOf<RoomSign?>(null) }
        val standTitle = exhibit?.let(::nameOf) ?: "Blindbox World"
        val standTime = remember(exhibit, unboxedAt[exhibit], sky.clock) { placardTime(unboxedAt[exhibit], sky.clock) }
        fun visitShop(): Boolean {
            if (!canNavigate() || movingItem || enteringShop) return false
            if (pendingDecor?.first == "shop") return true
            shopArrival = null
            val view = shortcutView("shop", DecorPose(CornerShop.at, CornerShop.yaw)) ?: return false
            if (!roomMotion.walkTo(view.x,view.z,view.heading,focusOnArrival = CornerShop.at)) return false
            furnishing.selected = null
            inspecting = null
            pendingDecor = "shop" to FloorPoint(view.x,view.z)
            return true
        }
        fun openCornerShop(): Boolean {
            if (!canNavigate() || movingItem || enteringShop) return false
            val eyePose = hmd?.latestData?.hmdPose ?: return false
            val root = refs.root ?: return false
            val eye = root.convertPositionFrom(eyePose.position, null)
            val forward = root.convertRotationFrom(eyePose.rotation,null).rotateVector(Vector3(0f,0f,-1f))
            if (!CornerShop.canEnter(shopArrival, FloorPoint(eye.x,eye.z), forward.x, forward.z) ||
                roomMotion.isNavigating || !roomMotion.framingTurnComplete) return visitShop()
            shopArrival = null
            enteringShop = true
            roomMotion.cancelWalk()
            furnishing.selected = null
            inspecting = null
            pendingDecor = null
            returnView = viewReturningFromShop(eye.x, eye.z)
            scope.launch {
                val mask = refs.curtain
                mask?.enabled = true
                for (i in 0..12) { mask?.takeIf { it.valid }?.setOpacity(i / 12f); delay(20) }
                discovery.visit("shop")
                inFurnitureShop = true
            }
            return true
        }


        fun closeRoomMenu() {
            val id = furnishing.selected ?: when (card) {
                RoomCard.MACHINE -> "machine"
                RoomCard.STAND -> "stand"
                else -> null
            }
            val root = refs.root
            val head = hmd?.latestData?.hmdPose
            val eye = if (root != null && head != null) root.convertPositionFrom(head.position,null) else null
            val from = eye?.let { FloorPoint(it.x,it.z) }
            val objectAt = if (card == RoomCard.SHOP && furnishing.swapSource == null) CornerShop.at else id?.let { furnishing.spot(it) }
            val forward = head?.rotation?.rotateVector(Vector3(0f,0f,-1f))
            val back = if (objectAt != null && from != null) FloorPoint(from.x-objectAt.x,from.z-objectAt.z)
                else forward?.let { val d=toRoot(it.x,it.z); FloorPoint(-d.first,-d.second) } ?: FloorPoint(0f,1f)
            val destination = from?.let { roomRetreat(it,back) }
            roomMotion.cancelWalk()
            furnishing.cancel(); furnishing.closeShop()
            wardrobeId=null; pickerPage=-1; placing=null; figureTarget=null; inspecting=null; pendingDecor=null
            zoomMenu=false; refs.rootAtMachine=false
            if (room == Room.MACHINE) room=Room.PLINTH
            refs.coin?.enabled=false
            card=RoomCard.CLOCK
            dismissedAt=destination ?: from
            hudRestoreUntil=SystemClock.uptimeMillis()+2500L
            if (destination != null && from != null) {
                roomMotion.observe(from, (head?.headingDegrees() ?: 0f) - refs.rootYaw)
                roomMotion.walkTo(destination.x, destination.z)
            }
            buzz()
        }

        fun returnToEntrance() {
            closeRoomMenu()
            roomMotion.cancelWalk()
            dismissedAt=FloorPoint(doorwayView.x,doorwayView.z)
            hudRestoreUntil=SystemClock.uptimeMillis()+2500L
            roomMotion.returnHome()
        }

        fun closePicker() {
            pickerPage = -1
            card = if (inspecting != null) RoomCard.PLACED else RoomCard.STAND
        }

        fun selectCollectible(id: String) {
            if (pickerPage < 0 || id !in ownedIds) return
            val previous = displayed
            if (id != previous) {
                val spot = placements[id]
                // A placed selection trades locations with the stand. A stored selection leaves the room alone.
                val editor = prefs.edit().putString("displayed", id).remove("placement.$id")
                if (previous != null) {
                    if (spot == null) editor.remove("placement.$previous")
                    else editor.putString("placement.$previous", spot.encode())
                }
                editor.apply()
                placedModels[id]?.enabled = false
                refs.island?.enabled = false
                refs.figYaw = 0f
                placements = placements.switchDisplay(previous, id)
                displayed = id
                if (inspecting != null) setRootView(false)
                inspecting = null
                buzz()
            }
            closePicker()
        }

        fun selectPlaced(id: String): Boolean {
            if (modalOpen() || furnishing.carrying != null || placing != null || id !in placements || room == Room.OPENING || room == Room.MACHINE) return false
            val from = roomMotion.position ?: return false
            val target = placements.getValue(id)
            val yaw = Math.toDegrees(atan2(from.x-target.x,from.z-target.z).toDouble()).toFloat()
            if (!roomMotion.walkTo(from.x,from.z,yaw)) return false
            inspecting = null
            hoveredDecor = null
            furnishing.selected = null
            pendingDecor = "placed:$id" to from
            buzz()
            return true
        }

        fun beginPlacement(id: String) {
            if (id !in owned || placing != null || furnishing.carrying != null) return
            figureTarget = null
            furnishing.selected = null
            placing = id
        }

        fun finishPlacement(spot: RoomSpot) {
            val id = placing ?: return
            if (!spot.inside() || id !in owned) return
            placements = placements + (id to spot)
            val editor = prefs.edit().putString("placement.$id", spot.encode())
            if (displayed == id) {
                displayed = FIGURE_IDS.firstOrNull { it in owned && it !in placements }
                editor.putString("displayed", displayed)
            }
            editor.apply()
            placing = null
            inspecting = null
            buzz()
        }

        fun confirmPlacement(): Boolean {
            val spot = shownPlacement ?: return false
            if (placing != null) finishPlacement(spot)
            else if (furnishing.carrying != null && furnishing.target?.allowed == true) finishDecor()
            else return false
            shownPlacement = null
            placePanel?.enabled = false
            return true
        }

        val currentConfirmPlacement by rememberUpdatedState(::confirmPlacement)

        fun backToRoom(): Boolean {
            if (room != Room.WORLD) return false
            WorldVerification.reset()
            round.stop(RoundPhase.PAUSED)
            go(Room.PLINTH)
            return true
        }

        fun enterWorld(id: String) {
            if (id !in owned) return
            WorldVerification.reset()
            inspecting = null
            furnishing.selected=null
            go(Room.WORLD, id) { figure = id; caught = emptySet(); round.reset() }
        }

        val ready = remember { mutableStateOf(false) }
        var shell by remember { mutableStateOf<Entity?>(null) }
        var shellLook by remember { mutableStateOf("") }
        var courtyard by remember { mutableStateOf<Entity?>(null) }
        var valleyCattle by remember { mutableStateOf<ValleyCattle?>(null) }
        val swimWake = remember(figure) { SwimWake() }
        var rippleWorld by remember { mutableStateOf<Entity?>(null) }
        var worldActor by remember { mutableStateOf<Entity?>(null) }
        var pondKoi by remember { mutableStateOf<PondKoi?>(null) }
        var worldWearables by remember { mutableStateOf<WorldWearables?>(null) }
        var terrain by remember { mutableStateOf<WorldTerrain?>(null) }
        var worldSkyEntity by remember { mutableStateOf<Entity?>(null) }
        var walkSurface by remember { mutableStateOf<Entity?>(null) }
        var worldDestination by remember { mutableStateOf<WorldDestination?>(null) }
        val stationPlacementFloors = remember { mutableListOf<Entity>() }
        val sticks = remember { CourtyardInput() }
        val keyInput = when {
            scene == Scene.WORLD -> sticks
            !ready.value -> null
            canNavigate() -> roomMotion.input
            else -> null
        }
        val currentKeys by rememberUpdatedState(keyInput?.keys)
        val activity = remember(context) {
            generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<com.jenn.blindboxworld.platform.LaunchActivity>().firstOrNull()
        }
        DisposableEffect(activity, keyInput) {
            activity?.navigationKeys = keyInput?.keys
            onDispose { activity?.navigationKeys = null }
        }
        val worldHud = remember { WorldHud(sticks, scope) }
        var hud by remember { mutableStateOf<Entity?>(null) }
        var headAnchor by remember { mutableStateOf<Entity?>(null) }
        var entryMask by remember { mutableStateOf<Entity?>(null) }
        LaunchedEffect(entry.active, ownedScene, worldSkyEntity, hud, entryMask) {
            val loading = entry.active
            ownedScene?.enabled = !loading
            worldSkyEntity?.enabled = !loading
            hud?.enabled = !loading
            entryMask?.enabled = loading
        }
        var nearMachine by remember { mutableStateOf(false) }
        val hudPanels = remember { mutableMapOf<String, Entity>() }
        var worldModalPresented by remember { mutableStateOf(false) }
        val pickupHints = remember { mutableListOf<Entity>() }
        DisposableEffect(currentKeys, scene) {
            if (scene == Scene.WORLD) {
                currentKeys?.onExit = { backToRoom() }
                currentKeys?.onJump = { sticks.requestJump() }
            } else if (keyInput === roomMotion.input) {
                currentKeys?.onExit = roomMotion.input::requestExit
            }
            onDispose { currentKeys?.onExit = null; currentKeys?.onJump = null }
        }
        fun restart() {
            worldDestination?.cancel()
            sticks.clear()
            round.reset()
            caught = emptySet()
            refs.sparks.filterNotNull().forEach { it.enabled = figure != "ballerina-capuccina" }
            terrain?.let { floor ->
                val p = floor.actorStart
                val info = infoOf(figure)
                val facing = floor.entryFacing(info)
                sticks.orbitYaw = 180f - facing
                worldActor?.place(p.x, p.y + info.swimClearance, p.z, ACTOR_HEIGHT / info.actorRigHeight, yaw = facing)
            }
            roundId++
        }
        DisposableEffect(Unit) { onDispose {
            sceneDisposed = true
            roomMotion.cancelWalk()
            sfx.stopAmbient()
            worldDestination?.cancel()
            worldSkyEntity?.releaseScene()
            headAnchor?.releaseScene()
            roomSigns.forEach { it.close() }
            roomSigns.clear()
            ownedScene?.releaseScene()
            ownedScene = null
            if (markedWorldLoad) prefs.edit().remove(loadMarker).apply()
            refs.reset()
        } }

        // Debug hook (debuggable builds only) to drive the flow on the emulator:
        // adb shell am broadcast -a com.jenn.blindboxworld.DEBUG -p com.jenn.blindboxworld --es cmd machine|coin|crank|lift|shake|open|plinth
        if ((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) DisposableEffect(Unit) {
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: android.content.Intent) {
                    when (i.getStringExtra("cmd")) {
                        "verify-curtain" -> { refs.curtain?.let { it.setOpacity(1f); it.enabled=i.getBooleanExtra("visible",true) } }
                        "open-owned-world" -> i.getStringExtra("figure")?.let(::enterWorld)
                        "verify-world" -> {
                            val id = i.getStringExtra("figure") ?: return
                            if (id !in FIGURE_IDS) return
                            WorldVerification.reset()
                            go(Room.WORLD, id) { figure = id; caught = emptySet(); round.reset(); WorldVerification.active = true }
                        }
                        "inspect-coast" -> {
                            if (!WorldVerification.active || scene != Scene.WORLD) return
                            val local = when (figure) {
                                "bananito" -> Vector3(-9.2f, -1.04f, -12.2f)
                                "strawberlina" -> Vector3(.93f, -1.79f, .77f)
                                else -> return
                            }
                            WorldVerification.focus = terrain?.let { it.origin + local * WORLD_SCALE }
                        }
                        "inspect-counter" -> {
                            if (!WorldVerification.active || figure != "bananito") return
                            WorldVerification.view = WorldVerification.View(Vector3(.35f,-.028f,-.85f),0f,-18f)
                        }
                        "inspect-falls" -> {
                            if (!WorldVerification.active || figure != "niu-lai") return
                            WorldVerification.view = WorldVerification.View(Vector3(-16.95f,-1.65f,.18f),122f,5f)
                        }
                        "inspect-swimmer" -> {
                            if (!WorldVerification.active || figure != "tralalero-tralala") return
                            val floor = terrain ?: return
                            val shark = worldActor ?: return
                            val at = (shark.pos() - floor.origin) / WORLD_SCALE
                            WorldVerification.view = WorldVerification.View(at + Vector3(.53f,.39f,.48f),48f,-17f)
                            if (i.getBooleanExtra("startRound",false)) round.play()
                        }
                        "inspect-villa" -> {
                            if (!WorldVerification.active || figure != "tung-tung-tung") return
                            WorldVerification.view = when (i.getStringExtra("view")) {
                                "pond" -> WorldVerification.View(Vector3(.06f, .02f, .06f), -108f, -23f)
                                "courtyard" -> WorldVerification.View(Vector3(-.08f, .04f, -.06f), 83f, -17f)
                                "lawn" -> WorldVerification.View(Vector3(-.30f, .08f, 1.72f), 152f, -25f)
                                else -> null
                            }
                            if (i.getBooleanExtra("startRound", false)) round.play()
                        }
                        "inspect-foyer" -> {
                            if (!WorldVerification.active || figure != "ballerina-capuccina") return
                            WorldVerification.view = when (i.getStringExtra("view")) {
                                "arch" -> WorldVerification.View(Vector3(.14f,-.12f,-1.24f),180f,20f)
                                "vault" -> WorldVerification.View(Vector3(.10f,-.20f,-1.12f),0f,72f)
                                "stacks-left" -> WorldVerification.View(Vector3(.28f,-.57f,1.88f),107f,7f)
                                "stacks-right" -> WorldVerification.View(Vector3(.32f,-.55f,1.91f),-105f,7f)
                                "lounge" -> WorldVerification.View(Vector3(.13f,-.71f,-.83f),-28f,-18f)
                                "lounge-above" -> WorldVerification.View(Vector3(-.63f,.54f,-3.47f),-135f,-40f)
                                "lawn" -> WorldVerification.View(Vector3(.21f,-.50f,-1.64f),-90f,4f)
                                else -> null
                            }
                        }
                        "inspect-pickup" -> {
                            if (scene != Scene.WORLD) return
                            val index = i.getIntExtra("index", -1)
                            WorldVerification.focus = terrain?.pickupPositions?.getOrNull(index)
                            Log.i("WorldVerification", "inspect $figure index=$index position=${WorldVerification.focus}")
                        }
                        "verify-route" -> {
                            if (scene != Scene.WORLD) return
                            WorldVerification.focus = null
                            WorldVerification.view = null
                            WorldVerification.walkFirst = i.getBooleanExtra("walkFirst",false)
                            WorldVerification.route = true
                            restart()
                            if (WorldVerification.active && i.getBooleanExtra("startRound", false)) round.play()
                        }
                        "verify-exit" -> backToRoom()

                        "machine" -> travel(true)
                        "plinth" -> travel(false)
                        "coin" -> insertCoin()
                        "crank" -> stopCrank()
                        "start" -> stopCrank()
                        "lift" -> if (refs.box != null) { val h = holdPoint(); moveBox(h.x, h.y, h.z); holdingUi = true }
                        "shake" -> repeat(i.getIntExtra("n", 6)) { onShakeReversal(2.5f) }
                        "open" -> openBox()
                        "coins" -> setCoins(i.getIntExtra("n", START_COINS))
                    }
                    Log.i("BlindboxGacha", "debug ${i.getStringExtra("cmd")} room=$roomNow step=$stepNow coins=$coinsNow")
                }
            }
            context.registerReceiver(receiver, android.content.IntentFilter("com.jenn.blindboxworld.DEBUG"), Context.RECEIVER_EXPORTED)
            onDispose { runCatching { context.unregisterReceiver(receiver) } }
        }

        fun placementSurface(entity: Entity) = listOf("placementWalls", "loftFloor", "stationFloor:", "placementPreview",
            "decor:", "placed:", "machine").any { entity.tagged(it) != null }

        // Keep SpatialView's modifier nodes mounted across placement transitions. Adding/removing
        // pointer nodes here detaches its native scene while the remembered entity owners survive.
        val floorHover = remember { GroundHover() }
        val displayedGazeFloor = remember(scene) { GroundHover() }
        var floorPinch by remember { mutableStateOf<FloorPoint?>(null) }
        var floorPinchStart by remember { mutableStateOf(0L) }
        fun beginFloorPinch(at: FloorPoint?) {
            floorPinch = at
            floorPinchStart = SystemClock.uptimeMillis()
        }
        fun chosenHeading(at: FloorPoint): Float? {
            val start = floorPinch ?: return null
            if (start.distanceTo(at)>.15f || SystemClock.uptimeMillis()-floorPinchStart < 420) return null
            val end = displayedGazeFloor.current()?.hit ?: return null
            if (hypot(end.x-at.x,end.z-at.z)<.25f) return null
            return Math.toDegrees(atan2(at.x-end.x,at.z-end.z).toDouble()).toFloat()
        }
        var groundPress by remember(scene) { mutableStateOf<GroundPress?>(null) }
        fun groundPressAt(p: Vector3): GroundPress? {
            val surface = (if (scene == Scene.WORLD) walkSurface else refs.root) ?: return null
            val hit = roomContent?.localHitPosition(p, surface) ?: return null
            val eye = hmd?.latestData?.hmdPose?.position?.let { surface.convertPositionFrom(it, null) } ?: return null
            return GroundPress(eye, hit)
        }
        fun exitThroughDoor(): Boolean {
            if (scene != Scene.HOME || sceneDisposed || entry.active) return false
            roomMotion.cancelWalk()
            onExitDoor()
            return true
        }
        fun objectAt(entity: Entity?): String? = entity?.let { hit ->
            hit.tagged("decor:")?.getName()?.substringAfter(':') ?: when {
                hit.tagged("machine") != null || hit.tagged("slot") != null || hit.tagged("crank") != null -> "machine"
                hit.tagged("roomExitDoor") != null -> "roomExitDoor"
                hit.tagged("shopEntranceButton") != null -> "shopEntranceButton"
                hit.tagged("cornerShopHit") != null -> "shop"
                else -> hit.tagged("placed:")?.getName()
            }
        }

        fun updateGroundHover() {
            if (!ready.value || movingItem) {
                floorHover.clear()
                hoveredDecor = null
                return
            }
            val surface = if (scene == Scene.WORLD) walkSurface else refs.root
            val head = hmd?.latestData?.hmdPose
            val active = if (scene == Scene.WORLD) round.phase == RoundPhase.PLAYING else canNavigate()
            var visible = false
            var aimedDecor: String? = null
            if (surface != null && head != null && active && !entry.active) {
                val usePointer = mouseInside || SystemClock.uptimeMillis()-lastHoverEvent < 100 || !placementPointer.hasTrackedAim
                val panelPoint = panelContact?.takeIf { usePointer && scene == Scene.HOME && floorHoverPanel?.enabled == true }
                val mouse = panelPoint?.let { Vector3(it.x,.018f,it.z) } ?: mouseAim?.takeIf { usePointer }
                    ?.let { roomContent?.localHitPosition(it, surface) }
                val (eye, dir) = if (mouse == null) placementPointer.ray(head, ground = true) else
                    head.position to (surface.convertPositionTo(mouse, null) - head.position).normalize()
                val hit = surface.scene?.rayCast(eye, dir, 50f, CollisionCastHitMode.NEAREST, CollisionGroup(CollisionGroup.COLLISION_GROUP_ALL))?.results?.firstOrNull()
                // Mouse hover may arrive with the floor intersection before physics publishes
                // a hit for that frame. Use the compositor contact when it is on walkable ground.
                if (scene == Scene.HOME) aimedDecor = objectAt(hit?.entity)
                if (scene == Scene.HOME) {
                    val localEye = surface.convertPositionFrom(eye, null)
                    val localHit = hit?.let { surface.convertPositionFrom(it.position, null) }
                    val floor = when {
                        aimedDecor != null && aimedDecor != "wool-rug" -> null
                        panelPoint != null -> panelPoint
                        localHit != null -> floorContact(RoomSpot(localHit.x,localHit.y,localHit.z))
                        mouse != null -> floorContact(RoomSpot(mouse.x,mouse.y,mouse.z))
                        else -> {
                            val end = surface.convertPositionFrom(eye + dir, null)
                            projectedRoomFloor(RoomSpot(localEye.x,localEye.y,localEye.z), RoomSpot(end.x,end.y,end.z))
                        }
                    }
                    val through = if (panelPoint != null) Vector3(panelPoint.x,.018f,panelPoint.z)
                        else localHit ?: mouse ?: surface.convertPositionFrom(eye + dir, null)
                    if (floor != null && RoomFloor.isWalkable(floor)) {
                        floorHover.show(GroundPress(localEye, Vector3(floor.x, when {
                            panelPoint != null -> .018f
                            localHit != null || mouse != null -> through.y
                            else -> 0f
                        }, floor.z)))
                        visible = true
                    }
                } else if (hit != null) {
                    val local = surface.convertPositionFrom(hit.position, null)
                    if (hit.entity.tagged("walkSurface") != null) {
                        val margin = hit.entity.tagged("walkSurfaceMargin") != null
                        val press = GroundPress(surface.convertPositionFrom(eye, null), local, margin)
                        val goal = worldDestination?.target(press, margin)
                        if (goal != null) {
                            floorHover.show(press)
                            visible = true
                        }
                    }
                }
            }
            hoveredDecor = aimedDecor
            if (!visible) floorHover.clear()
        }
        val currentHoverUpdate by rememberUpdatedState(::updateGroundHover)
        val mouseHover = Modifier.pointerInput(scene, placing, furnishing.carrying) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val pointer = event.changes.firstOrNull()
                    val hovering = event.type == PointerEventType.Move || event.type == PointerEventType.Enter
                    if (pointer != null && (hovering || pointer.type == PointerType.Mouse || !placementPointer.hasTrackedAim) &&
                        event.type != PointerEventType.Exit) {
                        val hit = pointer.position3d()
                        lastHoverEvent = SystemClock.uptimeMillis()
                        mouseInside = pointer.type == PointerType.Mouse
                        mouseAim = Vector3(hit.x, hit.y, hit.z)
                    } else {
                        mouseAim = null
                        mouseInside = false
                    }
                    if (hovering || event.type == PointerEventType.Exit) currentHoverUpdate()
                    val down = event.changes.firstOrNull { it.pressed && !it.previousPressed }
                    if (down != null) {
                        val p = down.position3d()
                        val tracked = if (down.type == PointerType.Mouse || !placementPointer.hasTrackedAim) null else floorHover.current()
                        groundPress = displayedGazeFloor.current() ?: tracked ?: groundPressAt(Vector3(p.x,p.y,p.z))
                    }
                    if (scene == Scene.WORLD) continue
                    if (!movingItem || (event.type != PointerEventType.Move && event.type != PointerEventType.Enter)) continue
                    val mouse = event.changes.firstOrNull { it.type == PointerType.Mouse && !it.pressed }
                    if (mouse == null) {
                        if (event.changes.any { it.type != PointerType.Mouse }) hoverPoint = null
                        continue
                    }
                    val p = mouse.position3d()
                    hoverPoint = Vector3(p.x, p.y, p.z)
                    aimPlacement(hoverPoint)
                }
            }
        }

        // Keep the native pointer's 3D intersection throughout a mouse press or pinch.
        val surfacePointer = Modifier.pointerInput(scene, placing, furnishing.carrying) {
            if (placing == null) return@pointerInput
            detectSpatialPointerEvent(context, targetedToEntity = TargetEntity.any(::placementSurface)) { pointers ->
                pointers.firstOrNull { it.pressed }?.position3D?.let { hit ->
                    dragPoint = Vector3(hit.x, hit.y, hit.z)
                    aimPlacement(dragPoint)
                }
                false // Leave the tap/drag recognizers responsible for confirmation.
            }
        }

        fun walkOnFloor(point: FloorPoint) {
            if (!canNavigate() || movingItem || !RoomFloor.isWalkable(point)) return
            val heading = chosenHeading(point)
            val focus = heading?.let {
                val (dx,dz) = rotY(0f,-1f,it)
                RoomSpot(point.x+dx,0f,point.z+dz)
            }
            if (roomMotion.walkTo(point.x,point.z,heading,focus)) {
                pendingDecor = null
                furnishing.selected = null
                inspecting = null
                if (room == Room.MACHINE) room = Room.PLINTH
            }
        }

        fun tapFloorPanel(point: FloorPoint, gazeAtPress: FloorPoint?) {
            val destination = gazeAtPress ?: point
            val root = refs.root ?: return
            val eye = hmd?.latestData?.hmdPose?.position ?: return
            val ray = root.convertPositionTo(Vector3(destination.x,.018f,destination.z),null) - eye
            val hit = root.scene?.rayCast(eye, ray.normalize(), ray.length()+.04f, CollisionCastHitMode.NEAREST,
                CollisionGroup(CollisionGroup.COLLISION_GROUP_ALL))?.results?.firstOrNull()
            val objectId = objectAt(hit?.entity)
            when (val id = objectId) {
                null -> walkOnFloor(destination)
                "roomExitDoor" -> exitThroughDoor()
                "shopEntranceButton" -> openCornerShop()
                "shop" -> visitShop()
                else -> if (id.startsWith("placed:")) selectPlaced(id.substringAfter(':')) else selectDecor(id)
            }
        }

        // Look + pinch taps on 3D entities.
        val tap = Modifier.pointerInput(scene, placing, furnishing.carrying) {
            detectSpatialTapGesture(context, targetedToEntity = TargetEntity.any { e ->
                val placementSurface = listOf("placementWalls", "loftFloor", "stationFloor:").any { e.tagged(it) != null }
                if (e.tagged("roomExitDoor") != null || e.tagged("shopEntranceButton") != null || e.tagged("cornerShopHit") != null || e.tagged("walkSurface") != null || e.tagged("worldPickup:") != null) true
                else if (placementSurface) placing != null || furnishing.carrying != null ||
                    ((e.tagged("loftFloor") != null || e.tagged("stationFloor:") != null) && canNavigate())
                else listOf("box", "decor:", "placed:", "placementPreview", "coin", "slot", "crank", "machine").any { e.tagged(it) != null }
            }) { v ->
                val hit = v.targetEntity ?: return@detectSpatialTapGesture
                if (hit.tagged("roomExitDoor") != null) {
                    exitThroughDoor()
                    return@detectSpatialTapGesture
                }
                if (modalOpen()) return@detectSpatialTapGesture
                val station = hit.tagged("stationFloor:")?.getName()?.substringAfter(':')
                when {
                    hit.tagged("shopEntranceButton") != null -> openCornerShop()
                    hit.tagged("cornerShopHit") != null -> visitShop()
                    hit.tagged("worldPickup:") != null -> {
                        val index = hit.tagged("worldPickup:")!!.getName().substringAfter(':').toInt()
                        if (round.phase == RoundPhase.PLAYING && index !in caught) worldDestination?.selectPickup(index)
                        groundPress = null
                    }
                    hit.tagged("walkSurface") != null -> {
                        val pressed = groundPress ?: displayedGazeFloor.current() ?: groundPressAt(Vector3(v.position.x,v.position.y,v.position.z))
                        groundPress = null
                        if (pressed != null && round.phase == RoundPhase.PLAYING) {
                            worldDestination?.select(pressed, pressed.margin ?: (hit.tagged("walkSurfaceMargin") != null))
                        }
                    }
                    furnishing.carrying != null -> hit.tagged("decor:")?.getName()?.substringAfter(':')?.let(::selectDecor)
                    placing != null -> {
                        val previewHit = hit.tagged("placementPreview") != null
                        if (shownPlacement == null || !previewHit) {
                            shownPlacement = null
                            dragPoint = null
                            if (!previewHit) aimPlacement(Vector3(v.position.x,v.position.y,v.position.z))
                            shownPlacement = figureTarget
                        }
                    }
                    hit.tagged("loftFloor") != null && canNavigate() -> {
                        val press = groundPress ?: displayedGazeFloor.current() ?: groundPressAt(Vector3(v.position.x, v.position.y, v.position.z))
                        groundPress = null
                        if (press != null) {
                            walkOnFloor(FloorPoint(press.hit.x,press.hit.z))
                        }
                    }
                    station != null -> selectDecor(station)
                    hit.tagged("decor:") != null -> {
                        val id = hit.tagged("decor:")!!.getName().removePrefix("decor:")
                        selectDecor(id)
                    }
                    hit.tagged("placed:") != null -> selectPlaced(hit.tagged("placed:")!!.getName().removePrefix("placed:"))
                    hit.tagged("coin") != null || hit.tagged("slot") != null -> if (roomNow == Room.MACHINE) insertCoin() else selectDecor("machine")
                    hit.tagged("crank") != null -> if (roomNow == Room.MACHINE) stopCrank() else selectDecor("machine")
                    hit.tagged("box") != null -> openBox()
                    hit.tagged("machine") != null -> selectDecor("machine")
                }
            }
        }
        // Pinch-drag: the coin into the slot, the crank around its axle, the box up to shake it.
        val drag = if (scene == Scene.HOME) Modifier.pointerInput(scene, placing, furnishing.carrying) {
            if (furnishing.carrying != null) return@pointerInput
            detectSpatialDragGesture(context, targetedToEntity = TargetEntity.any { e -> (if (movingItem) listOf("placementWalls", "loftFloor", "stationFloor:", "placementPreview", "decor:", "placed:", "machine") else listOf("box", "coin", "crank")).any { e.tagged(it) != null } },
                onDragStart = { at, v ->
                    val t = v.targetEntity
                    when {
                        modalOpen() -> Unit
                        movingItem -> { dragPoint = Vector3(at.x, at.y, at.z); aimPlacement(dragPoint) }
                        roomNow != Room.MACHINE -> Unit
                        t?.tagged("coin") != null && stepNow == Step.COIN -> { refs.coinDrag = true; refs.cox = 0f; refs.coy = 0f; refs.coz = 0f; buzz() }
                        t?.tagged("box") != null && stepNow == Step.BOX -> {
                            refs.holding = true; holdingUi = true
                            refs.strokeX = 0f; refs.strokeY = 0f; refs.dirX = 0; refs.dirY = 0; refs.ox = 0f; refs.oy = 0f; refs.oz = 0f
                            refs.lastRev = SystemClock.uptimeMillis()
                            val h = holdPoint(); moveBox(h.x, h.y, h.z)
                            buzz()
                        }
                    }
                },
                onDragEnd = {
                    if (movingItem && dragPoint != null) {
                        aimPlacement(dragPoint)
                        dragPoint = null
                    }
                    if (refs.holding) { refs.holding = false; holdingUi = false; dropBox() }
                    if (refs.coinDrag) {
                        refs.coinDrag = false
                        val c = refs.coin?.pos(); val s = gLocal(COIN_SLOT)
                        if (c != null && dist(c, s) < 0.11f) insertCoin()
                        else refs.coin?.let { val p = gLocal(COIN_SLOT, dz = .15f); it.place(p.x, p.y, p.z, 1.6f, yaw = GACHA_YAW, pitch = 90f) }
                    }
                },
                onDragCancel = { dragPoint = null; if (refs.holding) { refs.holding = false; holdingUi = false; dropBox() }; refs.coinDrag = false },
            ) { d ->
                if (modalOpen()) return@detectSpatialDragGesture
                val dx = meters(d.dragAmount.x)
                val dy = -meters(d.dragAmount.y)
                val dz = meters(d.dragAmount.z)
                val target = d.targetEntity
                if (movingItem) {
                    aimPlacement(dragPoint)
                    return@detectSpatialDragGesture
                }
                if (roomNow != Room.MACHINE) return@detectSpatialDragGesture
                when {
                    refs.coinDrag -> {
                        val (rx, rz) = toRoot(dx, dz)
                        refs.cox += rx; refs.coy += dy; refs.coz += rz
                        val p = gLocal(COIN_SLOT, dz = .15f)
                        refs.coin?.place(p.x + refs.cox, p.y + refs.coy, p.z + refs.coz, 1.6f, yaw = GACHA_YAW, pitch = 90f)
                        val c = refs.coin?.pos()
                        if (c != null && dist(c, gLocal(COIN_SLOT)) < 0.06f) { refs.coinDrag = false; insertCoin() }
                    }
                    target?.tagged("crank") != null && stepNow == Step.CRANK -> stopCrank()
                    refs.holding && stepNow == Step.BOX -> {
                        refs.ox = (refs.ox + dx).coerceIn(-.5f, .5f)
                        refs.oy = (refs.oy + dy).coerceIn(-.5f, .5f)
                        refs.oz = (refs.oz + dz).coerceIn(-.4f, .4f)
                        val (rx, rz) = toRoot(refs.ox, refs.oz)
                        val h = holdPoint()
                        moveBox(h.x + rx, h.y + refs.oy, h.z + rz, yaw = refs.strokeX * 160f, roll = -refs.strokeX * 120f)
                        val now = SystemClock.uptimeMillis()
                        fun axis(dd: Float, stroke: Float, dir: Int, set: (Float, Int) -> Unit) {
                            val s = stroke + dd
                            if (abs(s) > 0.03f) {
                                val sign = if (s > 0) 1 else -1
                                if (dir != 0 && sign != dir) {
                                    val dt = ((now - refs.lastRev).coerceAtLeast(30)) / 1000f
                                    refs.lastRev = now
                                    onShakeReversal(abs(s) / dt)
                                }
                                set(0f, sign)
                            } else set(s, dir)
                        }
                        axis(dx, refs.strokeX, refs.dirX) { s, dd -> refs.strokeX = s; refs.dirX = dd }
                        axis(dy, refs.strokeY, refs.dirY) { s, dd -> refs.strokeY = s; refs.dirY = dd }
                    }
                }
            }
        } else Modifier

        val pinchZoom = Modifier.pointerInput(scene) {
            detectSpatialScaleGesture(context) { event ->
                if (!modalOpen() && event.scaleValue > 0f) ViewZoom.scroll(6f * kotlin.math.ln(event.scaleValue))
            }
        }
        SpatialView(modifier = mouseHover.then(surfacePointer).then(tap).then(drag).then(pinchZoom), attachments = {
            // Every attachment has its own OS window and can own physical keyboard focus.
            fun keyPanel(id: String, content: @Composable () -> Unit) = AttachmentPanel(id) {
                NavigationKeyTarget(currentKeys) {
                    Box(Modifier.pointerInput(Unit) {
                        try {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(if (scene == Scene.WORLD) androidx.compose.ui.input.pointer.PointerEventPass.Initial
                        else androidx.compose.ui.input.pointer.PointerEventPass.Main)
                                    menuPointerHeld.set(event.changes.any { it.pressed })
                                }
                            }
                        } finally { menuPointerHeld.set(false) }
                    }) { content() }
                }
            }
            if (scene == Scene.WORLD) {
                keyPanel("gameMenu") {
                    CharacterStatusCard(round,caught.size,WORLD_PICKUPS,
                        onReturn = { backToRoom() }, onRestart = ::restart)
                }
                keyPanel("worldModal") {
                    if (worldModalPresented) when (round.phase) {
                        RoundPhase.INTRO -> Box(Modifier.onSizeChanged { size ->
                            if (size.width > 0) welcomeHeightToWidth = size.height.toFloat() / size.width
                        }) { WorldWelcome(figure, round::play) { backToRoom() } }
                        RoundPhase.FINISHED -> androidx.compose.animation.AnimatedVisibility(
                            visibleState = remember(roundId) {
                                androidx.compose.animation.core.MutableTransitionState(false).apply { targetState=true }
                            },
                            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(420)) +
                                androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(420),initialScale=.96f)
                        ) { WorldResult(round, figure, figure in paintingWins || figure in worldPaintings,
                            collected = figure in worldPaintings, claim = {
                                if (!round.preview && figure in paintingWins && figure !in worldPaintings) {
                                    worldPaintings = worldPaintings + figure
                                    prefs.edit().putStringSet("worldPaintings", worldPaintings).apply()
                                    buzz()
                                }
                            }, restart = ::restart, back = { backToRoom() }) }
                        else -> Unit
                    }
                }
            } else keyPanel("roomInterface") {
                Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                    if (card != RoomCard.WELCOME && card != RoomCard.CLOCK && card != RoomCard.HIDDEN && card != RoomCard.CARRY) RoomMenuClose(::closeRoomMenu)
                when (card) {
                    RoomCard.WELCOME -> if (introPage >= 0) HomeIntro(introPage, { introPage = it }, {
                        prefs.edit().putBoolean("homeIntroCompleted", true).apply()
                        introPage = -1
                        card = RoomCard.CLOCK
                    }, onExitDoor)
                    RoomCard.CLOCK -> {
                        GlassPill("${latestSky.clock}   ·   ${latestSky.city}", music = recordMusic,
                            onHome = ::returnToEntrance) { zoomMenu = true }


                    }
                    RoomCard.ZOOM -> ActionCard(320) {
                        ZoomActions()
                        if (placementPointer.canEnableSensors) CardAction("Enable gaze aiming", action = placementPointer::enableSensors)
                        CardAction(if (reducedMotion) "Travel: fade teleport" else "Travel: smooth walking") {
                            reducedMotion = !reducedMotion
                            prefs.edit().putBoolean("fadeTeleport", reducedMotion).apply()
                        }
                        CardAction("Done", action = ::closeRoomMenu)
                    }
                    RoomCard.MACHINE -> MachinePanel(step, coins, freeCoinReady, dailyUsed, firstCharacterPending, pendingPrize, lastAccessoryMessage,
                        onCoin = ::insertCoin, onFreeCoin = ::grantFreeCoin, onCrank = ::stopCrank,
                        onOpen = ::openBox, onExchange = { payForDraw(exchange = true) })
                    RoomCard.SHOP -> {
                        val fittingFigure = displayed ?: ownedIds.firstOrNull()
                        RoomLibrary(furnishing, coins, unlockedAccessories, onClose = ::closeRoomMenu, onTryAccessory = fittingFigure?.let { id ->
                            { item ->
                                val previous = equippedAccessories[id].orEmpty()
                                draftOutfit = ACCESSORIES.filter { it.id in previous && it.slot != item.slot }
                                    .mapTo(mutableSetOf()) { it.id } + item.id
                                furnishing.closeShop()
                                wardrobeId = id
                                card = RoomCard.ACCESSORIES
                                buzz()
                            }
                        }) { id ->
                            furnishing.buyOrCarry(id, coins) { coins = it }
                            if (furnishing.carrying != null) { inspecting = null; zoomMenu = false; buzz() }
                        }
                    }
                    RoomCard.CARRY -> furnishing.carrying?.let { id ->
                        val item = furnishing.pieces.getValue(id)
                        val refund = furnishing.returnAmount
                        Box(Modifier.onSizeChanged { if (it.width > 0) carryMenuAspect = it.height.toFloat()/it.width }) {
                            ActionCard(244) {
                                Text(item.title, fontSize=20.sp, fontWeight=FontWeight.Bold, color=Cream)
                                val hint = when {
                                    furnishing.replacement != null && currentSpot == null -> "This angle needs more space."
                                    replacementHint != null -> replacementHint.orEmpty()
                                    furnishing.replacement == null && currentSpot != null -> "Select Confirm rotation to keep this angle."
                                    options.isEmpty() && currentSpot == null -> "Try rotating the item to find a spot."
                                    else -> "Select Place here at a spot."
                                }
                                Text(hint, fontSize=16.sp, color=Cream)
                                CardAction("Cancel", action = ::closeRoomMenu)
                                if (refund > 0) {
                                    CardAction("Put back") {
                                        if (furnishing.returnPurchase(coins) { coins = it }) closeRoomMenu()
                                    }
                                    Text("Returns $refund coins", fontSize=15.sp, color=Cream)
                                }
                            }
                        }
                    }
                    RoomCard.DECOR -> (furnishing.selected)?.let { id ->
                        ActionCard {
                            val piece = furnishing.pieces.getValue(id)
                            var confirmSale by remember(id) { mutableStateOf(false) }
                            Text(piece.title,fontSize=21.sp,fontWeight=FontWeight.Bold,color=Cream)
                            if (confirmSale) {
                                Text("Are you sure you want to sell and remove this item for ${furnishing.salePrice(piece)} coins?", color=Cream)
                                CardAction("No", primary=true) { confirmSale = false }
                                CardAction("Yes") {
                                    if (furnishing.selected != id || !confirmSale) return@CardAction
                                    val supports = furnishing.surfaces().filter { it.id == id }
                                    val riders = placements.filterValues { p -> supports.any {
                                        p.x in it.x && p.z in it.z && abs(p.y-it.y)<.03f
                                    } }.keys
                                    confirmSale = false
                                    if (furnishing.sell(id,coins,riders) { coins = it }) {
                                        placements = placements - riders
                                        closeRoomMenu()
                                    }
                                }
                                return@ActionCard
                            }
                            if (id == "piggy-bank") Text("$coins " + if (coins == 1) "coin" else "coins",
                                fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Gold)
                            if (furnishing.hasRecordControls(id)) CardAction(if(recordMusic.isPlaying) "Pause music" else "Play music",primary=true) {
                                recordMusic.toggle()
                                furnishing.selected=null
                                card=RoomCard.CLOCK
                            }
                            if (furnishing.pieces.getValue(id).swappableArt)
                                CardAction("Swap artwork") { furnishing.openArtSwap(id) }
                            if (furnishing.pieces.getValue(id).movable && furnishing.moved(id)) CardAction("Reset position") { resetDecor(id) }
                            if (resetBlocked == id) Text("Clear the original spot first.", color = Cream)
                            if (furnishing.pieces.getValue(id).movable) CardAction("Move item") { furnishing.begin(id) }
                            if (furnishing.pieces.getValue(id).movable) {
                                CardAction("Remove and sell") { confirmSale = true }
                                Text("Sale price · ${furnishing.salePrice(furnishing.pieces.getValue(id))} coins", color = Cream)

                            }
                            CardAction("Step back", action = ::closeRoomMenu)
                        }
                    }
                    RoomCard.PLACING -> ActionCard {
                        Text("Pinch the floor or a shelf, then select Place item", color = Color.White, fontSize = 19.sp)
                        if (placementPointer.canEnableSensors) CardAction("Enable hand and eye tracking", action = placementPointer::enableSensors)
                        CardAction("Cancel", action = ::closeRoomMenu)
                    }
                    RoomCard.STAND, RoomCard.PLACED -> {
                        val id = if (card == RoomCard.PLACED) inspecting else displayed
                        ActionCard {
                            if (card == RoomCard.STAND && ownedIds.isEmpty()) {
                                Text("Your collection is empty. Draw your first character at the gumball machine.",
                                    style = com.pico.spatial.ui.design.PicoTheme.typography.bodyMedium, color = Cream)
                                CardAction("Take me there", primary = true) { selectDecor("machine") }
                            } else if (card == RoomCard.STAND && id == null) {
                                Text("Choose a character from your collection to display here.",
                                    style = com.pico.spatial.ui.design.PicoTheme.typography.bodyMedium, color = Cream)
                            }
                            if (id != null) {
                                CardAction("Enter world", primary = true) { enterWorld(id) }
                                CardAction("Add accessories") {
                                    draftOutfit = equippedAccessories[id].orEmpty()
                                    wardrobeId = id
                                    card = RoomCard.ACCESSORIES
                                }
                            }
                            if (ownedIds.size > 1 || (id == null && ownedIds.isNotEmpty())) CardAction("Change collectible") {
                                pickerPage = ownedIds.indexOf(displayed).coerceAtLeast(0) / 4
                                card = RoomCard.PICKER
                            }
                            if (id != null) {
                                CardAction(if (card == RoomCard.STAND) "Remove from shelf" else "Move item") { beginPlacement(id) }
                            }
                            if (card == RoomCard.PLACED && id != null) CardAction("Reset position") {
                                placements = placements - id
                                displayed = id
                                prefs.edit().remove("placement.$id").putString("displayed", id).apply()
                                inspecting = null
                                closeRoomMenu()
                            }
                            CardAction("Step back", action = ::closeRoomMenu)
                        }
                    }
                    RoomCard.ACCESSORIES -> wardrobeId?.let { id ->
                        AccessoryLibrary(id, unlockedAccessories, draftOutfit,
                            onTry = { item ->
                                if (item.id in unlockedAccessories) {
                                    draftOutfit = if (item.id in draftOutfit) draftOutfit - item.id else
                                        ACCESSORIES.filter { it.id in draftOutfit && it.slot != item.slot }
                                            .map { it.id }.toSet() + item.id
                                    buzz()
                                }
                            },
                            onCancel = ::closeRoomMenu,
                            onSave = { saveAccessories(id, draftOutfit); closeRoomMenu() })
                    }
                    RoomCard.PICKER -> if (pickerPage >= 0) {
                        CollectiblePicker(ownedIds, displayed, pickerPage,
                            onPage = { pickerPage = it.coerceIn(0, ownedIds.lastIndex / 4) },
                            onSelect = ::selectCollectible, onClose = ::closeRoomMenu)
                    }
                    RoomCard.HIDDEN -> Unit
                }
                }
            }
            if (scene != Scene.WORLD) {
                AttachmentPanel("walkableFloorHover") {
                    WalkableFloorHover({ point, isMouse ->
                        panelContact = point
                        if (isMouse) mouseInside = point != null
                        if (point != null) {
                            lastHoverEvent = SystemClock.uptimeMillis()
                            mouseAim = null
                        }
                        currentHoverUpdate()
                    }, { displayedGazeFloor.current()?.hit?.let { FloorPoint(it.x, it.z) } }, ::beginFloorPinch, ::tapFloorPanel)
                }
                keyPanel("crankCue") {
                    if (card == RoomCard.MACHINE && room == Room.MACHINE && step == Step.CRANK)
                        Box(Modifier.clickable(onClick = ::stopCrank)) { Chip("Press to stop", Gold, 22) }
                }
                keyPanel("trayCue") {
                    if (card == RoomCard.MACHINE && room == Room.MACHINE && step == Step.BOX)
                        Box(Modifier.clickable(onClick = ::openBox)) { Chip("Tap to open", Gold, 22) }
                }
                keyPanel("travelCurtain") { TravelCurtain() }
            }
            if (scene == Scene.HOME) {
                repeat(4) { index ->
                    AttachmentPanel("furnitureOption$index") {
                        val rotation = index == 3 && furnishing.replacement == null
                        Column(Modifier.width((if (rotation) 238 else 160).dp)) {
                            CardAction(if (rotation) "Confirm rotation" else if (index == 3) "Place here" else "Place here · ${index + 1}", primary = true) {
                                chooseFurnitureSpot(index)
                            }
                        }
                    }
                }
                repeat(3) { index ->
                    for (side in listOf(-1, 1)) {
                        AttachmentPanel("furnitureRotation${index}_$side") {
                            FurnitureRotationButton(side) {
                                if (index !in rotationSites.indices) return@FurnitureRotationButton
                                furnishing.rotate(-side)
                                buzz()
                            }
                        }
                    }
                }
                AttachmentPanel("placeItem") {
                    Column(Modifier.width(160.dp)) {
                        CardAction("Place item", primary = true) { currentConfirmPlacement() }
                    }
                }
            }
            keyPanel("entryLoading") { EntranceLoading(entry) }
            keyPanel("plus") { Chip(plusText, Gold, 30) }
        }, initial = { content, panels ->
            if (sceneDisposed || ownedScene != null) return@SpatialView
            sfx.preload()
            val root = Entity().apply { components.set(TransformComponent()); setName("sceneRoot") }
            root.enabled = !entry.active
            if (scene != Scene.WORLD) root.setOpacity(0f)
            content.addEntity(root)
            refs.root = root
            ownedScene = root
            refs.plus = panels.entity("plus")?.also { it.enabled = false }
            // The loader and gameplay HUD share head tracking, but only the
            // loader is visible while models and textures are being uploaded.
            val head = Entity().apply { components.set(TransformComponent()); place(0f, 1.6f, 0f) }
            content.addEntity(head)
            headAnchor = head
            val overlay = Entity().apply { components.set(TransformComponent()); enabled = !entry.active }
            head.addChild(overlay)
            hud = overlay
            hmd?.latestData?.hmdPose?.let { pose ->
                head.components[TransformComponent::class.java]?.apply {
                    setPosition(pose.position); setQuaternion(pose.rotation)
                }
            }
            panels.entity("entryLoading")?.let {
                it.place(0f,0f,-1.2f,3.5f/converter.dpToLength(1024.dp,LengthUnit.Meters))
                it.enabled = entry.active; head.addChild(it); entryMask = it
                if (scene == Scene.WORLD) publishWorldWelcome(content, it, figure)
            }
            entry.reached(10)
            when (scene) {
                Scene.WORLD -> {
                    val originalBeach = figure == "bananito"
                    val dreamHouse = figure == "strawberlina"
                    val gardenPond = figure == "secret-capybara-toilet"
                    val valley = figure == "niu-lai"
                    val isTung = figure == "tung-tung-tung"
                    val originalFoyer = figure == "ballerina-capuccina"
                    val meshOnly = meshFolder != null
                    val panoramaMesh = meshOnly && !dreamHouse
                    if (!originalBeach && !meshOnly) {
                        val sky = "horizon.glb"
                        val horizon = Entity.loadSuspend("asset://worlds/$figure/$sky")
                        horizon.enabled = !entry.active
                        content.addEntity(horizon)
                        worldSkyEntity = horizon
                    }
                    val info = infoOf(figure)
                    val floor = WorldTerrain.load(context, figure)
                    terrain = floor
                    entry.reached(25)
                    val scenery = Entity().apply { components.set(TransformComponent()) }
                    root.addChild(scenery)
                    courtyard = scenery
                    val world = Entity().apply { components.set(TransformComponent()) }
                    val origin = floor.origin
                    world.place(origin.x, origin.y, origin.z, WORLD_SCALE)
                    scenery.addChild(world)
                    roomContent = content
                    walkSurface = world
                    if (panoramaMesh)
                        world.addChild(Entity.loadSuspend("asset://worlds/$figure/$meshFolder/sky.glb"))
                    if (valley) {
                        world.addChild(Entity.loadSuspend("asset://worlds/$figure/$meshFolder/lake-bed.glb"))
                        world.addChild(Entity.loadSuspend("asset://worlds/$figure/$meshFolder/lake-ledge.glb"))
                        world.addChild(Entity.loadSuspend("asset://worlds/$figure/$meshFolder/hills-and-herd.glb"))
                        world.addChild(Entity.loadSuspend("asset://worlds/$figure/$meshFolder/wooded-mountains.glb"))
                        valleyCattle = ValleyCattle.attach(world, context)
                    }
                    floor.mountPickSurface(world)
                    worldDestination = WorldDestination(floor, world, round::destinationSelected)
                    val folder = "worlds/$figure"
                    val scans = folder
                    // A native GPU reset can kill the process before Kotlin can catch an error.
                    // Keep a durable marker during upload so the next entry can recover.
                    val interrupted = !meshOnly && prefs.getBoolean(loadMarker, false)
                    val safeKey = "useHeadsetScan/$scanProfile"
                    if (interrupted) prefs.edit().putBoolean(safeKey, true).apply()
                    val fullDetail = !meshOnly && !interrupted &&
                        !prefs.getBoolean(safeKey, false) && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        prefs.edit().putBoolean(loadMarker, true).commit()
                    }
                    markedWorldLoad = fullDetail || interrupted
                    val scanFolder = if (fullDetail) scans else "$scans/headset"
                    val useMesh = meshOnly
                    val environmentFiles = when {
                        figure == "chill-guy" -> listOf("$folder/meadow/path.glb", "$folder/meadow/ground-cover.glb", "$folder/meadow/planting.spz")
                        isTung -> listOf("$folder/villa/pond-bed.glb", "$folder/villa/lily-pads.glb",
                            "$folder/villa/villa-joinery.glb", "$folder/villa/lawn-and-road.glb",
                            "$folder/villa/lawn-blades.glb", "$folder/villa/hillside.glb", "$folder/villa/main-pavilion.glb") +
                            List(4) { "$folder/villa/courtyard-$it.glb" }
                        figure == "tralalero-tralala" -> listOf("$folder/temple/reef.spz") +
                            List(16) { "$folder/temple/tile-$it.glb" }
                        gardenPond -> listOf("$folder/garden-pond/path-and-bed.glb",
                            "$folder/garden-pond/shore-stones.glb", "$folder/garden-pond/banks.spz")
                        panoramaMesh -> (if (originalFoyer) listOf("flight", "panelling", "windows", "window-stone", "window-bars", "parkland",
                            "library-arch", "gallery-vault", "light-fittings", "reading-room", "seating", "lounge-floor").map { "$folder/foyer/$it.glb" } else emptyList()) + List(4) { "$folder/$meshFolder/panorama-$it.glb" } +
                            List(16) { "$folder/$meshFolder/tile-$it.glb" }
                        dreamHouse -> listOf("$folder/$meshFolder/garden.glb", "$folder/$meshFolder/castle.glb") +
                            List(16) { "$folder/$meshFolder/tile-$it.glb" }
                        originalBeach -> listOf("$folder/sand-clean.spz", "$folder/cocktail-huts.glb")
                        else -> List(info.sections) { "$scanFolder/section-$it.spz" }
                    }
                    Log.i("WorldVerification", "Loading $figure from ${environmentFiles.first()} (${environmentFiles.size} assets)")
                    for ((section, path) in environmentFiles.withIndex()) {
                        val part = Entity.loadSuspend("asset://$path")
                        if (path.endsWith(".spz")) part.setSplatPerformanceMode(!originalBeach && !gardenPond && !isTung && figure != "tralalero-tralala" && figure != "chill-guy")
                        world.addChild(part)
                        repeat(if (useMesh || fullDetail) 8 else 1) { withFrameNanos { } }
                        entry.reached(25 + 40 * (section + 1) / environmentFiles.size)
                    }
                    val propAsset = when (figure) {
                        "strawberlina" -> "cliff-garden.glb"
                        "bananito" -> "counter-cocktails.glb"
                        else -> null
                    }
                    if (propAsset != null) world.addChild(Entity.loadSuspend("asset://$folder/$propAsset"))
                    entry.reached(66)
                    if (hasRippleWater(figure)) rippleWorld = world
                    else if (info.hasWater && !gardenPond) world.addChild(Entity.loadSuspend("asset://$folder/water.glb"))
                    if (figure == "secret-capybara-toilet") pondKoi = PondKoi.attach(context, world)
                    val toy = loadProp(when {
                        info.alwaysSwimming -> "asset://$folder/swimming-shark.glb"
                        isTung -> "asset://tung-walking.glb"
                        else -> "asset://$folder/actor.glb"
                    })
                    worldWearables = WorldWearables.attach(context, toy, figure, equippedAccessories[figure].orEmpty())
                    val start = floor.actorStart
                    val facing = floor.entryFacing(info)
                    sticks.orbitYaw = 180f - facing
                    toy.place(start.x, start.y + info.swimClearance, start.z, ACTOR_HEIGHT / info.actorRigHeight, yaw = facing)
                    scenery.addChild(toy)
                    worldActor = toy
                    entry.reached(80)
                    val pickupAsset = if (isTung) "asset://tung-wood.glb" else "asset://$folder/pickup.glb"
                    val pickup = loadProp(pickupAsset)
                    floor.pickupPositions.forEachIndexed { i, p ->
                        val item = if (i == 0) pickup else pickup.clone(Entity.CloneOptions(true, true))
                            ?: loadProp(pickupAsset)
                        item.setName("worldPickup:$i")
                        item.mountPickupHit()
                        item.place(p.x, p.y, p.z, yaw = pickupYaw(figure,i))
                        scenery.addChild(item)
                        item.enabled = i !in caught && (!originalFoyer || round.phase != RoundPhase.INTRO)
                        refs.sparks[i] = item

                    }
                    check(refs.sparks.count { it?.valid == true } == WORLD_PICKUPS) { "World must load all 30 pickups before play" }
                    refs.sparks.filterNotNull().forEach { item ->
                        val hint = Entity().apply { components.set(TransformComponent()); enabled = false }
                        hint.addChild(glowSphere(.025f, Color4(1f, .83f, .28f, 1f)).apply { place(0f, .34f, 0f) })
                        hint.addChild(Entity().apply {
                            components.set(TransformComponent())
                            components.set(com.pico.spatial.core.ecs.ModelComponent(
                                com.pico.spatial.core.ecs.resource.MeshResource.createBox(Vector3(.009f, .22f, .009f), 0f),
                                glowMaterial(Color4(1f, .83f, .28f, 1f))))
                            place(0f, .21f, 0f)
                        })
                        item.addChild(hint)
                        pickupHints.add(hint)
                    }
                    hmd?.latestData?.hmdPose?.let { pose ->
                        root.place(pose.position.x, pose.position.y - 1.55f, pose.position.z, yaw = pose.headingDegrees())
                    }
                    // Register native windows during loading, then move them to the character's scene on entry.
                    fun mount(id: String, scale: Float) = panels.entity(id)?.also { panel ->
                        panel.place(0f, 0f, -1.65f, scale)
                        overlay.addChild(panel)
                        hudPanels[id] = panel
                        panel.enabled = false
                    }
                    mount("worldModal", 1.45f / converter.dpToLength(WORLD_PANEL_DP.dp, LengthUnit.Meters))
                    val gameMenu = mount("gameMenu", 1.35f)
                    worldHud.mount(content, gameMenu)
                }
                else -> {
                    val initialLook = latestSky.look
                    var arrivalPose = hmd?.latestData?.hmdPose
                    while (arrivalPose == null && hmd != null && !sceneDisposed) {
                        withFrameNanos { }
                        arrivalPose = hmd.latestData?.hmdPose
                    }
                    refs.rootYaw = root.alignView(returnView, arrivalPose)
                    repeat(4) { i ->
                        panels.entity("furnitureOption$i")?.let {
                            root.addChild(it)
                            it.enabled = false
                            it.components.set(AccessibilityComponent(if (i == 3) "Place here" else "Place here · ${i+1}", if (i == 3) "Current furniture position" else "Furniture spot ${i+1}")
                                .apply { isAccessibilityElement = true })
                            content.setAccessibilityActions(it, "room.furniture.spot.${i+1}") {
                                onClick(if (i == 3) "Confirm current spot" else "Place here") { chooseFurnitureSpot(i) }
                            }
                            optionPanels[i] = it
                        }
                    }
                    repeat(3) { i ->
                        for (side in listOf(-1, 1)) {
                            panels.entity("furnitureRotation${i}_$side")?.let {
                                root.addChild(it)
                                it.enabled = false
                                rotationPanels[i to side] = it
                            }
                        }
                    }
                    placePanel = panels.entity("placeItem")?.also { panel ->
                        root.addChild(panel)
                        panel.enabled = false
                        registerPlaceButton(content, panel) { currentConfirmPlacement() }
                    }
                    bankSign = RoomSign(root, "decor:piggy-bank", .30f, .10f).also { sign ->
                        roomSigns.add(sign)
                        sign.show(coins) { bankImage(context, coins) }
                        val spot = furnishing.visualSpot("piggy-bank")
                        sign.entity.place(spot.x, spot.y+.35f, spot.z)
                        sign.entity.enabled = furnishing.visibleAtAim("piggy-bank")
                        sign.entity.makeTappable(Vector3(.30f,.10f,.012f),0f)
                        sign.entity.components.set(AccessibilityComponent("Piggy bank balance", "$coins coins").apply { isAccessibilityElement = true })
                        content.setAccessibilityActions(sign.entity,"room.bank.balance") { onClick("Inspect piggy bank") { selectDecor("piggy-bank") } }
                    }
                    shell = loadLoft(context,initialLook).also { root.addChild(it) }
                    shellLook = initialLook
                    entry.reached(40)
                    val shop = loadProp("asset://props/corner-shop.glb")
                    root.addChild(shop)
                    shop.place(CornerShop.at.x, 0f, CornerShop.at.z, yaw=CornerShop.yaw)
                    refs.shopWindow = shop
                    entry.reached(52)
                    RoomSign(shop, "shopEntranceButton", .56f, .133f).also { sign ->
                        roomSigns.add(sign)
                        sign.show("Enter shop") { roomButtonImage("Enter shop") }
                        sign.entity.place(0f,.84f,.09f)
                        sign.entity.makeTappable(Vector3(.56f,.133f,.016f),0f)
                        sign.entity.components.set(AccessibilityComponent("Enter shop","Enter the furniture showroom").apply { isAccessibilityElement = true })
                        content.setAccessibilityActions(sign.entity,"room.shop.enter") { onClick("Enter shop") { openCornerShop() } }
                    }
                    shopHit = Entity().apply {
                        components.set(TransformComponent())
                        setName("cornerShopHit")
                        components.set(InteractableComponent())
                        components.set(CollisionComponent(collisionShape=listOf(ShapeResource.createBox(Vector3(1.63f,1.31f,.05f))), physicsMaterial=PhysicsMaterialResource()))
                        components.set(AccessibilityComponent("Corner shop","Approach the storefront").apply { isAccessibilityElement=true })
                        shop.addChild(this)
                        place(0f,1.60f,.035f)
                        enabled = false
                    }
                    shopHit?.let { target ->
                        target.components.set(AccessibilityComponent("Corner shop", "Approach the storefront").apply { isAccessibilityElement = true })
                        content.setAccessibilityActions(target, "room.shop") { onClick("Go to shop") { visitShop() } }
                    }
                    floorGuide = FloorGuide().also { root.addChild(it.entity) }
                    val foreground = RoomHudForeground(overlay,root)
                    roomForeground = foreground
                    roomContent = content
                    destinationMarker = Entity().apply { components.set(TransformComponent()) }.also(root::addChild)
                    floorHoverPanel = panels.entity("walkableFloorHover")?.also { panel ->
                        root.addChild(panel)
                        panel.place(0f,.018f,0f,FLOOR_PANEL_METERS/converter.dpToLength(FLOOR_PANEL_DP.dp,LengthUnit.Meters),pitch=-90f)
                        panel.enabled = false
                    }
                    floorTarget = roomFloorTarget(content).also { root.addChild(it) }
                    RoomSign(root, "roomExitDoor", .54f, .14f).also { sign ->
                        roomSigns.add(sign)
                        sign.show("Exit door") { roomButtonImage("Exit door") }
                        // The walnut door faces into the loft along -Z; its front is at z=4.25.
                        sign.entity.place(-1.88f, 1.35f, 4.225f, yaw=180f)
                        sign.entity.makeTappable(Vector3(.54f,.14f,.025f),0f)
                        sign.entity.components.set(AccessibilityComponent("Exit door","Return to the Door 404 landing")
                            .apply { isAccessibilityElement = true })
                        content.setAccessibilityActions(sign.entity,"room.exit-door") { onClick("Exit door") { exitThroughDoor() } }
                    }
                    panels.entity("roomInterface")?.let {
                        it.components.set(AccessibilityComponent("Room controls", "Time and place").apply {
                            isAccessibilityElement = true
                        })
                        content.setAccessibilityActions(it, "room.controls") { }
                        it.place(0f,.38f,-1.65f,2.18f)
                        foreground.actionAnchor.place(0f,.38f,-1.65f,2.18f)
                        foreground.layer.addChild(it)
                        roomPanel = it
                    }
                    // Background audio starts only when the user plays the record player.
                    refs.presentationHead = overlay
                    panels.entity("travelCurtain")?.let {
                        val width=converter.dpToLength(1024.dp,LengthUnit.Meters)
                        it.place(0f,0f,-.5f,3f/width)
                        overlay.addChild(it); it.enabled=false; refs.curtain=it
                    }
                    val mount = Entity().apply { components.set(TransformComponent()) }
                    val station = furnishing.visualSpot("machine")
                    mount.place(station.x, station.y, station.z)
                    root.addChild(mount)
                    mount.addChild(stationFloorTarget(true).apply { place(0f,0f,0f,yaw=GACHA_YAW); enabled = false; stationPlacementFloors.add(this) })
                    refs.machineMount = mount
                    refs.crankCue = panels.entity("crankCue")?.also { it.enabled = false; mount.addChild(it) }
                    refs.trayCue = panels.entity("trayCue")?.also { it.enabled = false; mount.addChild(it) }
                    val machine = loadProp("asset://props/gachapon.glb")
                    machine.place(0f, 0f, 0f, yaw = GACHA_YAW)
                    mount.addChild(machine); refs.machine = machine
                    // Local highlights keep enamel, candy and glass readable through the night cycle.
                    machine.addChild(Entity().apply {
                        components.set(TransformComponent())
                        components.set(com.pico.spatial.core.ecs.PointLightComponent(Color4(1f,.94f,.92f,1f), 165f, 2.4f))
                        place(-.68f,1.93f,.94f)
                    })
                    refs.stock = GlobeStock.mount(machine)
                    entry.reached(75)
                    val crank = mountMachineCrank(mount)
                    refs.crank = crank
                    placeCrank()
                    val standMount=Entity().apply { components.set(TransformComponent()) }
                    refs.standMount=standMount
                    val stand=furnishing.spot("stand")
                    standMount.place(stand.x,stand.y,stand.z-ISLAND_Z)
                    root.addChild(standMount)
                    standMount.addChild(stationFloorTarget(false).apply { place(0f,0f,ISLAND_Z); enabled = false; stationPlacementFloors.add(this) })
                    val grass = loadProp("asset://props/display-grass.glb")
                    grass.place(0f, ISLAND_Y + .012f, ISLAND_Z, .47f)
                    standMount.addChild(grass)
                    RoomSign(standMount, "emptyStandQuestion", .27f, .27f).also { sign ->
                        roomSigns.add(sign)
                        sign.show("?") { emptyStandQuestionImage() }
                        sign.entity.place(0f, EXHIBIT_FOOT_Y + .20f, ISLAND_Z)
                        sign.entity.enabled = displayed == null
                        emptyStandMark = sign.entity
                    }
                    standSign = RoomSign(root, "exhibitPlacard", .345f, .115f).also { sign ->
                        roomSigns.add(sign)
                        sign.show(standTitle to standTime) { placardImage(standTitle, standTime) }
                        sign.entity.components.set(AccessibilityComponent("Display stand placard","$standTitle. $standTime").apply { isAccessibilityElement = true })
                        placeStandPlacard(sign.entity, furnishing)
                    }
                    val vit = loadProp("asset://props/vitrine.glb")
                    vit.place(0f, ISLAND_Y, ISLAND_Z)
                    sfx.makeObjectSource(vit)
                    standMount.addChild(vit); refs.vitrine = vit
                    entry.reached(89)
                    if (scene == Scene.HOME) {
                        machine.setName("machine")
                        machine.components.set(CollisionComponent(collisionShape = listOf(
                            ShapeResource.createBox(Vector3(.67f, .90f, .44f)).offsetByTranslation(Vector3(0f, .45f, 0f)),
                            ShapeResource.createSphere(.55f).offsetByTranslation(Vector3(0f, GlobeMix.CENTER_Y, 0f))
                        ), physicsMaterial = PhysicsMaterialResource()))
                        machine.components.set(InteractableComponent())
                        machine.components.set(HoverEffectComponent())
                        registerFurnitureAction(content,machine,furnishing.pieces.getValue("machine")) { selectDecor("machine") }
                        sfx.makeObjectSource(crank)
                        val glowAt = gLocal(CRANK_AXLE, dz = .083f)
                        refs.crankGlow = machineHighlight(.119f).also {
                            it.place(glowAt.x, glowAt.y, glowAt.z,yaw=GACHA_YAW,pitch=90f)
                            it.enabled = false
                            mount.addChild(it)
                        }
                        val prizeAt = gLocal(TRAY_REST, dy = .095f, dz = .105f)
                        refs.prizeGlow = machineHighlight(.128f).also {
                            it.place(prizeAt.x, prizeAt.y, prizeAt.z,yaw=GACHA_YAW,pitch=90f)
                            it.enabled = false
                            mount.addChild(it)
                        }
                        refs.slot = Entity().apply {
                            components.set(TransformComponent()); setName("slot")
                            components.set(CollisionComponent(collisionShape = listOf(ShapeResource.createBox(Vector3(.12f, .15f, .06f))),
                                physicsMaterial = PhysicsMaterialResource()))
                            components.set(InteractableComponent())
                            val p = gLocal(COIN_SLOT, dz = .02f); place(p.x, p.y, p.z, yaw = GACHA_YAW)
                        }.also { sfx.makeObjectSource(it); mount.addChild(it) }
                        refs.chute = Entity().apply { components.set(TransformComponent()); val p = gLocal(CHUTE_MOUTH); place(p.x, p.y, p.z) }
                            .also { sfx.makeObjectSource(it); mount.addChild(it) }
                        refs.coin = loadProp("asset://props/coin.glb").also { c ->
                            c.setName("coin")
                            c.components.set(CollisionComponent(collisionShape = listOf(ShapeResource.createSphere(0.045f)), physicsMaterial = PhysicsMaterialResource()))
                            c.components.set(InteractableComponent()); c.components.set(HoverEffectComponent())
                            sfx.makeObjectSource(c); c.enabled = false; mount.addChild(c)
                        }
                        refs.light = warmLight().also { mount.addChild(it) }
                        if (step == Step.BOX) {
                            registerDispensedPrize(content, mountPrize())
                            val t = gLocal(TRAY_REST)
                            moveBox(t.x,t.y,t.z)
                        }
                        refs.plus?.let { root.addChild(it) }
                        if (room == Room.MACHINE) setRootView(true)
                    }
                }
            }
            ready.value = true
            entry.reached(96)
            if (scene == Scene.WORLD) Log.i("WorldVerification", "ready $figure pickups=${refs.sparks.count { it != null }}")
        })

        LaunchedEffect(ready.value) {
            if (!ready.value) return@LaunchedEffect
            val root = refs.root ?: return@LaunchedEffect
            if (scene != Scene.WORLD) {
                for (f in 0..12) { root.setOpacity(f / 12f); delay(25) }
                entry.reached(100)
            }
            if (scene == Scene.HOME) spawnCoin()
            if (scene == Scene.WORLD && markedWorldLoad) {
                delay(5000)
                prefs.edit().remove(loadMarker).apply()
                markedWorldLoad = false
            }
        }
        if (scene != Scene.WORLD) {
            DisposableEffect(furnishing) { onDispose { RoomFloor.setFurnishings(null) } }
            LaunchedEffect(furnishing.saved,furnishing.carrying) { RoomFloor.setFurnishings(furnishing.obstacles()) }
            LaunchedEffect(standSign, standTitle, standTime) {
                standSign?.let { sign ->
                    sign.show(standTitle to standTime) { placardImage(standTitle, standTime) }
                    sign.entity.components[AccessibilityComponent::class.java]?.value = "$standTitle. $standTime"
                }
            }
            LaunchedEffect(standSign, furnishing.visualPose("stand"), furnishing.visibleAtAim("stand")) {
                standSign?.let { placeStandPlacard(it.entity, furnishing) }
            }
            LaunchedEffect(bankSign, coins) {
                bankSign?.let { sign ->
                    sign.show(coins) { bankImage(context, coins) }
                    sign.entity.components[AccessibilityComponent::class.java]?.value = "$coins coins"
                }
            }
            LaunchedEffect(bankSign) {
                val label = bankSign?.entity ?: return@LaunchedEffect
                val root = refs.root ?: return@LaunchedEffect
                var yaw = 0f
                while (true) withFrameNanos {
                    val bank = furnishing.visualSpot("piggy-bank")
                    hmd?.latestData?.hmdPose?.position?.let { root.convertPositionFrom(it, null) }?.let { eye ->
                        yaw = Math.toDegrees(atan2(eye.x-bank.x,eye.z-bank.z).toDouble()).toFloat()
                    }
                    label.place(bank.x, bank.y+.35f, bank.z, yaw=yaw)
                    label.enabled = furnishing.visibleAtAim("piggy-bank")
                }
            }
            LaunchedEffect(shell,roomContent) {
                val current=shell ?: return@LaunchedEffect
                val root=refs.root ?: return@LaunchedEffect
                val content=roomContent ?: return@LaunchedEffect
                decorateRoom(context,current,root,content,furnishing,recordMusic,decorBounds,
                    { hoveredDecor },
                    { pendingDecor?.first ?: furnishing.selected ?: inspecting?.let { "placed:$it" }
                        ?: if (room == Room.MACHINE) "machine" else if (furnishing.shopOpen) "shop" else null },
                    { id -> when {
                        id == "machine" -> refs.machine
                        id == "shop" -> refs.shopWindow
                        id.startsWith("placed:") -> placedModels[id.substringAfter(':')]
                        else -> null
                    } },
                    { hmd?.latestData?.hmdPose?.position },
                    { id -> !discovery.hasVisited(id) && canNavigate() && !movingItem && card == RoomCard.CLOCK && roomMotion.goal == null }, ::selectDecor)
            }
            LaunchedEffect(ready.value, furnishing.saved) {
                val root = refs.root ?: return@LaunchedEffect
                if (!ready.value) return@LaunchedEffect
                val bases = listOf("record-player","piggy-bank").filter(furnishing::needsBase).map { id ->
                    val piece = furnishing.pieces.getValue(id)
                    val p = furnishing.spot(id)
                    val mesh = com.pico.spatial.core.ecs.resource.MeshResource.createBox(Vector3(piece.width,p.y,piece.depth),.012f)
                    val material = glowMaterial(Color4(.23f,.18f,.14f,1f))
                    val base = Entity().apply {
                        components.set(TransformComponent())
                        components.set(com.pico.spatial.core.ecs.ModelComponent(mesh,material))
                        root.addChild(this)
                        place(p.x,p.y/2,p.z,yaw=furnishing.pose(id).yaw)
                    };
                    { base.releaseScene(); mesh.close(); material.close(); Unit }
                }
                try { kotlinx.coroutines.awaitCancellation() } finally { bases.forEach { it() } }
            }
            LaunchedEffect(ready.value, entry.active, furnishing.carrying, rotationSites, options, currentSpot, card, carryMenuAspect) {
                val root = refs.root ?: return@LaunchedEffect
                val item = furnishing.pieces[furnishing.carrying] ?: return@LaunchedEffect
                val menu = roomPanel ?: return@LaunchedEffect
                if (!ready.value || entry.active || card != RoomCard.CARRY) return@LaunchedEffect
                val spots = options.mapIndexed { index, pose -> index to pose }.toMutableList()
                currentSpot?.let { spots.add(3 to it) }
                val outlines = spots.map { PlacementOutline(root,item,it.second) }
                val volumes = spots.map { placementVolume(item,it.second) }
                val controls = rotationPanels.values + optionPanels.values
                val spotScale = .40f / converter.dpToLength(160.dp, LengthUnit.Meters)
                val turnScale = ROTATION_BUTTON_METRES / converter.dpToLength(ROTATION_BUTTON_DP.dp,LengthUnit.Meters)
                val menuWidth = .36f
                val menuScale = menuWidth / converter.dpToLength(244.dp,LengthUnit.Meters)
                val menuRadius = menuWidth*.5f*hypot(1f,carryMenuAspect)
                fun show(panel: Entity?, position: FurnitureControl?, scale: Float) {
                    if (panel == null) return
                    if (position != null) {
                        val v = position.view
                        panel.place(v.x,v.y,v.z,scale*position.scale,yaw=v.heading)
                        if (panel.getParent() != root) root.addChild(panel)
                    }
                    panel.enabled = position != null
                }
                try {
                    controls.forEach { it.enabled = false; it.removeFromParent() }
                    withFrameNanos { }
                    withFrameNanos { }
                    var lastEye: Vector3? = null
                    var heading: Float? = null
                    var menuPlaced = false
                    while (true) {
                        withFrameNanos { }
                        val head = hmd?.latestData?.hmdPose ?: continue
                        if (menu.getParent() != root) continue
                        val eye = root.convertPositionFrom(head.position,null)
                        if (lastEye?.let { (it-eye).length() < .012f } == true && (!menuPlaced || menu.enabled)) continue
                        lastEye = eye
                        if (heading == null) heading = head.headingDegrees()-refs.rootYaw
                        val layout = FurnitureControlLayout(RoomSpot(eye.x,eye.y,eye.z),hudOccluders)
                        for ((index, pose) in spots) {
                            val yaw = Math.toDegrees(atan2(eye.x-pose.at.x,eye.z-pose.at.z).toDouble()).toFloat()
                            val rotation = index == 3 && furnishing.replacement == null
                            val anchor = placementButtonSpot(item,pose,yaw)
                            val panel = optionPanels[index]
                            if (index == 3) panel?.components?.get(AccessibilityComponent::class.java)?.label =
                                if (rotation) "Confirm rotation" else "Place here"
                            show(panel,layout.spot(anchor, if (rotation) .33f else .24f),spotScale)
                        }
                        for ((index,pose) in rotationSites.withIndex()) {
                            val yaw = Math.toDegrees(atan2(eye.x-pose.at.x,eye.z-pose.at.z).toDouble()).toFloat()
                            for (side in listOf(-1,1)) {
                                val anchor = rotationButtonSpot(item,pose,yaw,side)
                                show(rotationPanels[index to side],layout.spot(anchor,.19f),turnScale)
                            }
                        }
                        val menuLocation = layout.menu(heading,menuRadius,volumes)
                        menuPlaced = menuLocation != null
                        show(menu,menuLocation,menuScale)
                    }
                } finally {
                    controls.forEach { it.enabled = false }
                    outlines.forEach { it.close() }
                }
            }
            LaunchedEffect(ready.value, placing, furnishing.carrying) {
                if (!ready.value || placing == null) return@LaunchedEffect
                val root = refs.root ?: return@LaunchedEffect
                val walls = placementWallTarget()
                root.addChild(walls)
                try {
                    var anchoredAt: RoomSpot? = null
                    while (true) {
                        withFrameNanos { }
                        aimPlacement(dragPoint ?: hoverPoint)
                        val item = furnishing.carrying?.let(furnishing.pieces::get)
                        val at = shownPlacement
                        val head = hmd?.latestData?.hmdPose
                        val button = placePanel ?: continue
                        button.enabled = at != null && head != null
                        if (at == null || head == null) {
                            anchoredAt = null
                            continue
                        }
                        if (at == anchoredAt) continue
                        anchoredAt = at
                        val top = when {
                            item == null -> SHELF_FIGURE_HEIGHT
                            item.wall -> item.height * .5f
                            else -> item.height
                        }
                        val eye = root.convertPositionFrom(head.position, null)
                        val yaw = Math.toDegrees(atan2(eye.x - at.x, eye.z - at.z).toDouble()).toFloat()
                        button.place(at.x, at.y + top + .09f, at.z,
                            .38f / converter.dpToLength(160.dp, LengthUnit.Meters), yaw = yaw)
                    }
                } finally {
                    placePanel?.enabled = false
                    shownPlacement = null
                    dragPoint = null
                    walls.releaseScene()
                }
            }
            LaunchedEffect(ready.value,furnishing.carrying,placements) {
                if(!ready.value) return@LaunchedEffect
                val held=furnishing.carrying
                val surfaces=furnishing.surfaces().filter { it.id==held }
                val cargo=placements.filterValues { p -> surfaces.any { p.x in it.x && p.z in it.z && abs(p.y-it.y)<.03f } }
                androidx.compose.runtime.snapshotFlow { furnishing.target to furnishing.spot("stand") }.collect {
                    val stand=furnishing.visualSpot("stand")
                    if (refs.settled && refs.islandId != placing) refs.island?.enabled = furnishing.visibleAtAim("stand")
                    refs.standMount?.enabled = furnishing.visibleAtAim("stand")
                    refs.standMount?.place(stand.x,stand.y,stand.z-ISLAND_Z)
                    if(held!=null && cargo.isNotEmpty()) {
                        val before=furnishing.spot(held);val after=furnishing.visualSpot(held)
                        for((id,p) in cargo) placedModels[id]?.apply {
                            enabled = furnishing.visibleAtAim(held)
                            place(p.x+after.x-before.x,p.y+after.y-before.y,
                                p.z+after.z-before.z,scaleForHeight(SHELF_FIGURE_HEIGHT))
                        }
                    }
                }
            }
            LaunchedEffect(ready.value) {
                if (ready.value) refs.root?.let { root ->
                    navigateInterior(root, Interior.LOFT, { refs.rootYaw },
                        { if (canNavigate()) hmd?.latestData?.hmdPose else null },
                        roomMotion, { refs.rootYaw = it }, ::closeRoomMenu,
                        comfort = { reducedMotion }, transition = { move -> refs.blackTravel(move) })
                }
            }
            LaunchedEffect(ready.value, canNavigate(), placing, furnishing.carrying, floorTarget) {
                val showSurfaces = ready.value && (placing != null || furnishing.carrying != null)
                floorHoverPanel?.enabled = ready.value && canNavigate() && !showSurfaces
                floorTarget?.enabled = showSurfaces || (ready.value && canNavigate())
                stationPlacementFloors.forEach { it.enabled = ready.value && placing != null }
            }
            LaunchedEffect(ready.value, canNavigate()) {
                val active = ready.value && canNavigate()
                roomPads?.enabled = active
                if (!active) roomMotion.cancelWalk()
            }
            LaunchedEffect(ready.value, roomMotion.goal) {
                val marker = destinationMarker ?: return@LaunchedEffect
                val destination = roomMotion.goal
                if (destination != null) marker.place(destination.x, .037f, destination.z)
                marker.enabled = ready.value && destination != null
                floorTarget?.components?.get(AccessibilityComponent::class.java)?.value = roomMotion.status
            }
            LaunchedEffect(ready.value,sky.look) {
                val root = refs.root
                if (ready.value && root != null && shellLook != sky.look) {
                    val replacement = loadLoft(context,sky.look)
                    root.addChild(replacement)
                    shell?.let { it.removeFromParent(); it.destroy() }
                    shell = replacement
                    shellLook = sky.look
                }
            }
            LaunchedEffect(ready.value) {
                if (ready.value) refs.root?.let { animateWindows(it) { latestSky } }
            }
        }
        // The machine controls are only visible while interacting with the machine.
        if (scene == Scene.HOME) LaunchedEffect(ready.value, room, step, holdingUi) {
            if (!ready.value) return@LaunchedEffect
            val atMachine = room == Room.MACHINE || room == Room.OPENING
            refs.plus?.let { p ->
                val at = if (atMachine) machinePoint(Local(.42f, 1.42f, .30f)) else Vector3(0.45f, 1.55f, -1.3f)
                p.place(at.x, at.y, at.z, 1.0f, yaw = if (atMachine) GACHA_YAW - 25f else -15f)
            }
            if (room == Room.MACHINE) spawnCoin()
        }
        if (scene == Scene.HOME) {
            // Keep the room world-anchored during unboxing, preserving free head tracking.
            LaunchedEffect(ready.value, room, card, step) {
                val crankCue = refs.crankCue ?: return@LaunchedEffect
                val trayCue = refs.trayCue ?: return@LaunchedEffect
                val atMachine = card == RoomCard.MACHINE && room == Room.MACHINE
                crankCue.enabled = atMachine && step == Step.CRANK
                trayCue.enabled = atMachine && step == Step.BOX
                val crank = refs.crank
                val content = roomContent
                if (crankCue.enabled && crank != null && content != null) {
                    val at = gLocal(CRANK_AXLE, dy=.20f, dz=.11f)
                    crankCue.place(at.x,at.y,at.z,2.25f,yaw=GACHA_YAW)
                    publishMachineCrank(content, crank, crankCue) {
                        val active = room == Room.MACHINE && step == Step.CRANK
                        if (active) stopCrank()
                        active
                    }
                } else {
                    crank?.components?.get(AccessibilityComponent::class.java)?.isAccessibilityElement = false
                    crankCue.components[AccessibilityComponent::class.java]?.isAccessibilityElement = false
                }
                if (trayCue.enabled && content != null) {
                    val at = gLocal(TRAY_REST, dy=.25f, dz=.12f)
                    trayCue.place(at.x,at.y,at.z,2.25f,yaw=GACHA_YAW)
                    refs.box?.let { registerDispensedPrize(content, it) }
                    publishTrayCue(content, trayCue) {
                        val active = room == Room.MACHINE && step == Step.BOX && refs.box != null
                        if (active) openBox()
                        active
                    }
                } else trayCue.components[AccessibilityComponent::class.java]?.isAccessibilityElement = false
            }
            val machineSpot = furnishing.visualSpot("machine")
            LaunchedEffect(ready.value, machineSpot, furnishing.visibleAtAim("machine")) {
                if (ready.value) refs.machineMount?.apply {
                    enabled = furnishing.visibleAtAim("machine")
                    place(machineSpot.x, machineSpot.y, machineSpot.z)
                }
            }
        }
        val blowerOn = step == Step.CRANK
        if (scene == Scene.HOME) LaunchedEffect(ready.value, blowerOn) {
            if (!ready.value) return@LaunchedEffect
            if (blowerOn) refs.machine?.let { sfx.play(it, "whoosh", .9f) }
            refs.stock?.animate(blowerOn)
        }
        if (scene == Scene.HOME) LaunchedEffect(ready.value, step) {
            if (!ready.value || step != Step.DROP) return@LaunchedEffect
            val a = gLocal(CHUTE_MOUTH)
            val b = gLocal(TRAY_REST)
            val parcel = mountPrize()
            refs.chute?.let { sfx.play(it,"capsule_drop") }
            tween(.38f) { t ->
                moveBox(a.x+(b.x-a.x)*t, a.y+(b.y-a.y)*t*t, a.z+(b.z-a.z)*t,
                    scale=TRAY_BOX_SCALE*(.12f+.88f*easeOut(t)), roll=85f*(1f-t))
            }
            tween(.20f) { t -> moveBox(b.x,b.y + abs(sin(t*6.28f))*.016f*(1f-t),b.z) }
            moveBox(b.x,b.y,b.z)
            buzz()
            step = Step.BOX
            roomContent?.let { registerDispensedPrize(it, parcel) }
        }
        LaunchedEffect(coins, dailyUsed) { if (ready.value && scene == Scene.HOME) spawnCoin() }
        if (scene == Scene.HOME) {
            WardrobePreview(roomForeground, wardrobeId, draftOutfit)
            if (pickerPage >= 0) {
                CollectiblePickerPreview(roomForeground, ownedIds.drop(pickerPage * 4).take(4), equippedAccessories)
            }
            LaunchedEffect(ready.value, placements, equippedAccessories, furnishing.carrying) {
                val root = refs.root ?: return@LaunchedEffect
                if (!ready.value) return@LaunchedEffect
                val content: SpatialViewContent = roomContent ?: return@LaunchedEffect
                for (id in placedModels.keys - placements.keys) placedModels.remove(id)?.releaseScene()
                for (entry in placements.entries) {
                    val id = entry.key
                    val spot = entry.value
                    val outfit = equippedAccessories[id].orEmpty()
                    val model = placedModels[id]?.also { it.updateWornAccessories(id, outfit) }
                        ?: loadDressedFigure(id, outfit).also {
                        if (id !in placements) {
                            it.releaseScene()
                            return@LaunchedEffect
                        }
                        it.setName("placed:$id")
                        registerPlacedCollectible(content, it, id) { selectPlaced(id) }
                        it.makeTappable(Vector3(1.2f, 1.2f, 1.2f), .54f)
                        root.addChild(it)
                        placedModels[id] = it
                    }
                    model.place(spot.x, spot.y, spot.z, scaleForHeight(SHELF_FIGURE_HEIGHT))
                    model.enabled = id in placements && id != placing
                }
            }
            LaunchedEffect(ready.value, displayed, equippedAccessories[displayed]) {
                val root = refs.root ?: return@LaunchedEffect
                if (!ready.value) return@LaunchedEffect
                val id = displayed
                val outfit = equippedAccessories[id].orEmpty()
                if (id == refs.islandId) {
                    if (id != null) refs.island?.let { model ->
                        model.updateWornAccessories(id, outfit)
                        if (id == displayed) model.enabled = id != placing
                    }
                    return@LaunchedEffect
                }
                refs.island?.let { it.removeFromParent(); it.destroy() }
                refs.island = null
                refs.islandId = null
                if (id == null) return@LaunchedEffect
                val model = loadDressedFigure(id, outfit)
                if (id != displayed) {
                    model.releaseScene()
                    return@LaunchedEffect
                }
                val stand=furnishing.visualSpot("stand")
                model.place(stand.x,stand.y+EXHIBIT_FOOT_Y,stand.z,BOX_SCALE)
                root.addChild(model)
                refs.island = model
                refs.islandId = id
            }
            LaunchedEffect(ready.value, placing) {
                val root = refs.root ?: return@LaunchedEffect
                val id = placing ?: return@LaunchedEffect
                if (!ready.value) return@LaunchedEffect
                val model = loadDressedFigure(id, equippedAccessories[id].orEmpty())
                model.setName("placementPreview")
                model.enabled = false
                root.addChild(model)
                val original = placedModels[id] ?: refs.island?.takeIf { refs.islandId == id }
                original?.enabled = false
                try {
                    androidx.compose.runtime.snapshotFlow { figureTarget }.collect { spot ->
                        if (spot != null) model.place(spot.x,spot.y,spot.z,scaleForHeight(SHELF_FIGURE_HEIGHT))
                        model.enabled = spot != null
                    }
                } finally {
                    figureTarget = null
                    if (refs.root === root) {
                        model.releaseScene()
                        if (original != null && (original === refs.island || original === placedModels[id])) {
                            original.enabled = true
                        }
                    }
                }
            }
            LaunchedEffect(ready.value) {
                val root = refs.root ?: return@LaunchedEffect
                if (!ready.value) return@LaunchedEffect
                while (true) {
                    val pose=hmd?.latestData?.hmdPose
                    val head=pose?.position?.let { root.convertPositionFrom(it, null) }
                    val shopNearby = head != null && CornerShop.near(head.x,head.z) && canNavigate() && placing == null && furnishing.carrying == null
                    shopHit?.enabled = canNavigate() && !movingItem && roomMotion.goal == null
                    val fwd=pose?.rotation?.rotateVector(Vector3(0f,0f,-1f))
                    val direction=fwd?.let { toRoot(it.x,it.z) }
                    val facingShop = shopNearby && head != null && direction != null && run {
                        val dx = CornerShop.at.x - head.x
                        val dz = CornerShop.at.z - head.z
                        dx * direction.first + dz * direction.second > .75f * hypot(dx, dz)
                    }
                    dismissedAt?.let { at ->
                        if (SystemClock.uptimeMillis()>hudRestoreUntil && head != null && hypot(head.x-at.x,head.z-at.z)>.75f) dismissedAt=null
                    }
                    if (head != null && shopArrival?.distanceTo(FloorPoint(head.x,head.z))?.let { it > .45f } == true) shopArrival = null
                    pendingDecor?.let { (id, destination) ->
                        if (roomMotion.goal != destination && roomMotion.framingTurnComplete) {
                            if (roomMotion.lastArrival?.distanceTo(destination)?.let { it < .02f } == true &&
                                canNavigate() && !movingItem && (id == "shop" || id in furnishing.placedIds ||
                                    id.startsWith("placed:") && id.substringAfter(':') in placements)) {
                                if (id == "shop") {
                                    shopArrival = destination
                                    discovery.visit("shop")
                                } else openObjectActions(id)
                            }
                            pendingDecor = null
                        }
                    }
                    val guidesAllowed = canNavigate() && !movingItem && pendingDecor == null &&
                        roomMotion.goal == null && card == RoomCard.CLOCK
                    val nextGuide = discovery.nextSpot()
                    val guideSpot = nextGuide?.let { if (it == "shop") CornerShop.at else furnishing.spot(it) }
                    val guideApproach = nextGuide?.let { id -> shortcutView(id,
                        if (id == "shop") DecorPose(CornerShop.at, CornerShop.yaw) else furnishing.pose(id)) }
                    floorGuide?.update(nextGuide, head, guideSpot, guideApproach, guidesAllowed)
                    card = when {
                        introPage >= 0 -> RoomCard.WELCOME
                        furnishing.shopOpen -> RoomCard.SHOP
                        furnishing.carrying!=null -> RoomCard.CARRY
                        wardrobeId != null -> RoomCard.ACCESSORIES
                        pickerPage >= 0 -> RoomCard.PICKER
                        placing != null -> RoomCard.PLACING
                        room == Room.OPENING -> RoomCard.HIDDEN
                        zoomMenu -> RoomCard.ZOOM
                        inspecting != null && inspecting in placements -> RoomCard.PLACED
                        furnishing.selected=="stand" -> RoomCard.STAND
                        furnishing.selected!=null -> RoomCard.DECOR
                        pendingDecor!=null -> RoomCard.CLOCK
                        dismissedAt != null -> RoomCard.CLOCK
                        room == Room.MACHINE -> RoomCard.MACHINE
                        facingShop -> RoomCard.HIDDEN
                        else -> RoomCard.CLOCK
                    }
                    delay(40)
                }
            }
            val actionId = if (card == RoomCard.DECOR) furnishing.selected else null
            LaunchedEffect(ready.value, entry.active, card, step, inspecting, placements, actionId, furnishing.saved,
                furnishing.carrying, furnishing.replacement, furnishing.swapSource, placing) {
                val visiblePanel = roomPanel ?: return@LaunchedEffect
                val foreground = roomForeground ?: return@LaunchedEffect
                val root = refs.root ?: return@LaunchedEffect
                val isLibrary = card == RoomCard.ACCESSORIES
                val isLarge = isLibrary || card == RoomCard.PICKER || card == RoomCard.SHOP
                val inRoom = card in setOf(RoomCard.WELCOME, RoomCard.MACHINE, RoomCard.STAND, RoomCard.PLACED, RoomCard.DECOR,
                    RoomCard.PLACING, RoomCard.CARRY, RoomCard.SHOP)
                val surface = if (inRoom) root else if (isLarge) foreground.modalLayer else foreground.layer
                if (card == RoomCard.WELCOME || card == RoomCard.CARRY) {
                    if (!ready.value || entry.active) return@LaunchedEffect
                    // A native panel first registered during loading must spend a frame
                    // detached before it can receive gaze or draw over the loaded room.
                    visiblePanel.enabled = false
                    visiblePanel.removeFromParent()
                    withFrameNanos { }
                    withFrameNanos { }
                    visiblePanel.enabled = card != RoomCard.CARRY
                    surface.addChild(visiblePanel)
                } else if (visiblePanel.getParent() != surface) {
                    visiblePanel.removeFromParent()
                    surface.addChild(visiblePanel)
                }
                if (isLarge && !inRoom) foreground.fitModal(if (isLibrary) LIBRARY_DISTANCE else PICKER_DISTANCE)
                val panel = if (inRoom) visiblePanel else foreground.actionAnchor
                if (card != RoomCard.CARRY) visiblePanel.enabled = card != RoomCard.HIDDEN
                visiblePanel.components[AccessibilityComponent::class.java]?.value = when (card) {
                    RoomCard.WELCOME -> "Blindbox Home introduction"
                    RoomCard.CLOCK -> "Time and place"
                    RoomCard.CARRY -> "Place room item"
                    RoomCard.DECOR -> "Room item actions"
                    RoomCard.SHOP -> "Shop"
                    RoomCard.ZOOM -> "Room zoom"
                    RoomCard.MACHINE -> "Gumball machine"
                    RoomCard.STAND -> "Display stand"
                    RoomCard.PLACED -> "Collectible actions"
                    RoomCard.PLACING -> "Choose a position"
                    RoomCard.ACCESSORIES -> "Accessory library"
                    RoomCard.PICKER -> "Choose a collectible"
                    RoomCard.HIDDEN -> ""
                }
                when (card) {
                    RoomCard.CLOCK -> panel.place(0f,.26f,-1.65f,2.18f)
                    RoomCard.ZOOM -> panel.place(0f,.18f,-1.65f,1.7f)
                    RoomCard.DECOR, RoomCard.STAND, RoomCard.MACHINE, RoomCard.PLACED -> {
                        val id = when (card) {
                            RoomCard.STAND -> "stand"
                            RoomCard.MACHINE -> "machine"
                            else -> actionId
                        }
                        val item = id?.let(furnishing.pieces::get)
                        val spot = id?.let(furnishing::spot) ?: placements[inspecting] ?: return@LaunchedEffect
                        val rotation = if (item != null) furnishing.pose(item.id).yaw - item.baseYaw else 0f
                        val bounds = id?.let(decorBounds::get)
                        val half = bounds?.half ?: RoomSpot((item?.width ?: SHELF_FIGURE_HEIGHT)*.5f,
                            (item?.height ?: SHELF_FIGURE_HEIGHT)*.5f,(item?.depth ?: SHELF_FIGURE_HEIGHT)*.5f)
                        val (cx,cz) = rotY(bounds?.center?.x ?: 0f,bounds?.center?.z ?: 0f,rotation)
                        val center = RoomSpot(spot.x+cx,spot.y+(bounds?.center?.y ?: half.y),spot.z+cz)
                        val eye = hmd?.latestData?.hmdPose?.position?.let { root.convertPositionFrom(it,null) } ?: return@LaunchedEffect
                        val focus = decorMenuView(RoomSpot(eye.x,eye.y,eye.z),center,half,rotation)
                        val width = converter.dpToLength(320.dp,LengthUnit.Meters)
                        panel.place(focus.x,focus.y,focus.z,DECOR_MENU_WIDTH/width,yaw=focus.heading)
                    }
                    RoomCard.PLACING, RoomCard.CARRY -> {
                        val id = furnishing.replacement ?: furnishing.carrying
                        val item = id?.let(furnishing.pieces::get)
                        if (card == RoomCard.CARRY) return@LaunchedEffect // Positioned with the spot controls.
                        val at = when {
                            id != null && id in furnishing.placedIds -> furnishing.spot(id)
                            id != null -> CornerShop.at
                            else -> placements[placing] ?: furnishing.spot("stand")
                        }
                        val eye = hmd?.latestData?.hmdPose?.position?.let { root.convertPositionFrom(it,null) }
                        val yaw = Math.toDegrees(atan2((eye?.x ?: 0f)-at.x,(eye?.z ?: 0f)-at.z).toDouble()).toFloat()
                        val (dx,dz) = rotY(0f,.18f,yaw)
                        val height = if (item?.wall == true) .16f else (item?.height ?: .34f)+.26f
                        panel.place((at.x+dx).coerceIn(-3.9f,3.9f),(at.y+height).coerceIn(.85f,2.55f),
                            (at.z+dz).coerceIn(-4.04f,4.04f),1.5f,yaw=yaw)
                    }
                    RoomCard.ACCESSORIES -> {
                        val width = converter.dpToLength(LIBRARY_WIDTH_DP.dp, LengthUnit.Meters)
                        panel.place(0f, 0f, -LIBRARY_DISTANCE, LIBRARY_WIDTH_METERS / width)
                    }
                    RoomCard.WELCOME, RoomCard.SHOP -> {
                        val painting = furnishing.swapSource
                        if (card == RoomCard.SHOP && painting != null) {
                            while (hmd != null && hmd.latestData?.hmdPose == null) withFrameNanos { }
                            val pose = hmd?.latestData?.hmdPose ?: return@LaunchedEffect
                            val eye = root.convertPositionFrom(pose.position, null)
                            val placement = artPickerPlacement(RoomSpot(eye.x,eye.y,eye.z), furnishing.pose(painting), hudOccluders)
                            val at = placement.view
                            val width = converter.dpToLength(PICKER_WIDTH_DP.dp, LengthUnit.Meters)
                            panel.place(at.x, at.y, at.z, placement.width/width, yaw=at.heading)
                            return@LaunchedEffect
                        }
                        val welcome = card == RoomCard.WELCOME
                        val distance = if (welcome) 1.65f else 1.25f
                        if (welcome) while (hmd != null && hmd.latestData?.hmdPose == null) withFrameNanos { }
                        val pose = hmd?.latestData?.hmdPose ?: return@LaunchedEffect
                        val eye = root.convertPositionFrom(pose.position, null)
                        val forward = root.convertRotationFrom(pose.rotation, null).rotateVector(Vector3(0f,0f,-1f))
                        val length = hypot(forward.x, forward.z).coerceAtLeast(.001f)
                        val x = eye.x + forward.x / length * distance
                        val z = eye.z + forward.z / length * distance
                        val yaw = Math.toDegrees(atan2(eye.x-x, eye.z-z).toDouble()).toFloat()
                        val width = converter.dpToLength((if (welcome) HOME_INTRO_WIDTH else PICKER_WIDTH_DP).dp, LengthUnit.Meters)
                        val rise = if (welcome) distance * (forward.y / length).coerceIn(-.55f, .55f) else -.12f
                        val pitch = if (welcome) Math.toDegrees(atan2(rise, distance).toDouble()).toFloat() else 0f
                        panel.place(x, eye.y + rise, z, (if (welcome) .94f else 1.05f) / width, yaw = yaw, pitch = pitch)
                    }
                    RoomCard.PICKER -> {
                        val width = converter.dpToLength(PICKER_WIDTH_DP.dp, LengthUnit.Meters)
                        panel.place(0f, 0f, -PICKER_DISTANCE, PICKER_WIDTH_METERS / width)
                    }
                    RoomCard.HIDDEN -> Unit
                }
            }
        }
        // Meter decay, coin bob, crank pulse, museum turntable and proximity gating.
        if (scene == Scene.HOME) LaunchedEffect(ready.value) {
            if (!ready.value) return@LaunchedEffect
            var t = 0f
            while (true) {
                t += 0.04f
                val pulse = 0.5f + 0.5f * sin(t * 4f)
                if (roomNow == Room.MACHINE && stepNow == Step.BOX) {
                    if (!refs.holding) meter.floatValue = (meter.floatValue - 0.015f).coerceAtLeast(0f)
                    val m = meter.floatValue
                    refs.light?.setLight(LIGHT_MAX * m * m, RarityWarm)
                }
                refs.coin?.takeIf { step == Step.COIN && it.enabled && !refs.coinDrag }?.let { c ->
                    val p = gLocal(COIN_SLOT, dz = .15f)
                    c.place(p.x, p.y + sin(t * 3f) * .012f, p.z, 1.6f, yaw = GACHA_YAW + t * 90f, pitch = 90f)
                }
                // HMD tracking is in stage space; the teleport turns and translates the entire room.
                val head = hmd?.latestData?.hmdPose?.position
                val spot = furnishing.spot("machine")
                val localHead = head?.let { h -> refs.root?.let { it.convertPositionFrom(h, null) } }
                emptyStandMark?.let { mark ->
                    mark.enabled = displayed == null && refs.settled && room != Room.OPENING
                    if (mark.enabled && localHead != null) {
                        val stand = furnishing.visualSpot("stand")
                        val yaw = Math.toDegrees(atan2(localHead.x-stand.x, localHead.z-stand.z).toDouble()).toFloat()
                        val bob = if (reducedMotion) 0f else .014f * sin(t * 1.8f)
                        mark.place(0f, EXHIBIT_FOOT_Y + .20f + bob, ISLAND_Z, yaw = yaw)
                    }
                }
                val range = if (nearMachine) 2.88f else 2.67f
                nearMachine = localHead != null && hypot(localHead.x-spot.x, localHead.z-spot.z) <= range
                if (step == Step.CRANK) {
                    refs.crankAngle = (refs.crankAngle + .18f) % (2f * Math.PI.toFloat())
                    placeCrank()
                }
                refs.prizeGlow?.let {
                    it.enabled = nearMachine && room == Room.MACHINE && step == Step.BOX
                    if (it.enabled) it.setOpacity(.66f + .34f * pulse)
                }
                refs.crankGlow?.let { glow ->
                    glow.enabled = nearMachine && room == Room.MACHINE && step == Step.CRANK
                    if (glow.enabled) glow.setOpacity(.66f + .34f*pulse)
                }
                if (refs.settled && (roomNow == Room.PLINTH || roomNow == Room.REVEAL || roomNow == Room.MACHINE)) refs.island?.let { f ->
                    refs.figYaw = (refs.figYaw + 0.6f) % 360f
                    val yaw = if (refs.islandId == "ballerina-capuccina") 4.6f * sin(t * .4f) else refs.figYaw
                    val stand=furnishing.visualSpot("stand")
                    f.place(stand.x,stand.y+EXHIBIT_FOOT_Y,stand.z,BOX_SCALE,yaw=yaw)
                }
                if (!nearMachine && !refs.rootAtMachine && room == Room.MACHINE) room = Room.PLINTH
                delay(40)
            }
        }
        LaunchedEffect(ready.value, caught.size, round.phase) {
            val show = round.phase == RoundPhase.PLAYING && caught.size in 25 until WORLD_PICKUPS
            pickupHints.forEachIndexed { index, hint -> hint.enabled = show && index !in caught }
        }
        if (scene == Scene.WORLD) LaunchedEffect(ready.value, entry.active, round.phase) {
            if (!ready.value || entry.active) return@LaunchedEffect
            if (round.phase != RoundPhase.PLAYING) worldDestination?.cancel()
            val intro = round.phase == RoundPhase.INTRO
            if (figure == "ballerina-capuccina") refs.sparks.forEachIndexed { i, item ->
                item?.enabled = !intro && i !in caught
            }
            val panelRoot = refs.root ?: return@LaunchedEffect
            val modal = intro || round.phase == RoundPhase.FINISHED
            worldModalPresented = modal
            for (entity in hudPanels.values) {
                entity.enabled = false
                entity.removeFromParent()
            }
            val panel = when {
                modal -> hudPanels["worldModal"]
                round.phase == RoundPhase.PLAYING -> hudPanels["gameMenu"]
                else -> null
            }
            if (panel != null) {
                // Commit a detached display frame, as on restart, so the compositor
                // releases the loading-stage surface before mounting the playable panel.
                withFrameNanos { }
                withFrameNanos { }
                panel.enabled = true
                panelRoot.addChild(panel)
            }
            worldHud.show(round.phase)

        }
        LaunchedEffect(ready.value, walkSurface) {
            val world = walkSurface ?: return@LaunchedEffect
            if (ready.value && figure == "ballerina-capuccina") flyOverFoyerLawn(world)
        }
        LaunchedEffect(pondKoi) {
            val school = pondKoi ?: return@LaunchedEffect
            val start = android.os.SystemClock.elapsedRealtime()
            while (true) {
                school.update((android.os.SystemClock.elapsedRealtime() - start) / 1000f)
                delay(33)
            }
        }

        LaunchedEffect(rippleWorld) {
            rippleWorld?.let { world ->
                animateWorldWater(world, context, figure, swimWake, valleyCattle) {
                    hmd?.latestData?.hmdPose?.position?.let { world.convertPositionFrom(it, null) }
                }
            }
        }
        val canPointTurn by rememberUpdatedState(!entry.active && placing == null &&
            (if (scene == Scene.WORLD) round.phase == RoundPhase.PLAYING
             else canNavigate()))
        LaunchedEffect(ready.value, refs.root) {
            val root = refs.root ?: return@LaunchedEffect
            if (!ready.value) return@LaunchedEffect
            val target = GazeTarget(root)
            val guide = if(scene == Scene.HOME) FloorGuide().also { root.addChild(it.entity) } else null
            val turnLatch = PointTurnLatch()
            var previous = withFrameNanos { it }
            try {
                while (true) androidx.compose.runtime.withFrameNanos { frame ->
                    val dt=((frame-previous)*1e-9f).coerceIn(0f,.05f)
                    previous=frame
                    val contact = target.update(placementPointer.gazeRay(), hmd?.latestData?.hmdPose,
                        scene == Scene.HOME, !entry.active, walkSurface, if (scene == Scene.WORLD) worldDestination else null)
                    if (contact == null) displayedGazeFloor.clear() else displayedGazeFloor.show(contact)
                    val held = floorPinch
                    val yaw = held?.let(::chosenHeading)
                    guide?.direction(held?.takeIf { yaw != null && !movingItem },yaw ?: 0f)
                    val head = hmd?.latestData?.hmdPose
                    val allowTurn = canPointTurn && (scene == Scene.WORLD || furnishing.carrying != null || floorPinch == null)
                    val rehearsing = scene == Scene.HOME && introPage == 5 && !entry.active
                    val direction = if ((allowTurn || rehearsing) && head != null) placementPointer.pointingSide(head) else 0
                    placementPointer.turnCue = direction
                    val side = turnLatch.sample(if (allowTurn) direction else 0, SystemClock.uptimeMillis())
                    if (scene == Scene.WORLD && figure == "tung-tung-tung") sticks.handOrbitSide = side
                    else if (scene == Scene.WORLD) sticks.orbitYaw += side*POINT_TURN_RATE*dt
                    else roomMotion.handTurn = side
                }
            } finally {
                placementPointer.turnCue=0
                sticks.handOrbitSide=0
                roomMotion.handTurn=0
                displayedGazeFloor.clear()
                guide?.entity?.releaseScene()
                target.dispose()
            }
        }
        LaunchedEffect(ready.value, hud, courtyard, scene) {
            val headLayer = hud ?: return@LaunchedEffect
            val frame = (if(scene == Scene.WORLD) courtyard else refs.root) ?: return@LaunchedEffect
            if (ready.value) motionVignette(headLayer, frame, moving = {
                if (scene == Scene.WORLD) sticks.actorMoving.value || sticks.cameraOrbitMoving
                else roomMotion.isNavigating || !roomMotion.framingTurnComplete
            }) { placementPointer.turnCue }
        }
        // Tracked hands, gaze and camera motion have fresh poses on the display clock.
        LaunchedEffect(ready.value, movingItem) {
            currentHoverUpdate()
            if (ready.value && !movingItem) {
                while (true) androidx.compose.runtime.withFrameNanos { currentHoverUpdate() }
            }
        }
        LaunchedEffect(headAnchor) {
            val transform = headAnchor?.components?.get(TransformComponent::class.java) ?: return@LaunchedEffect
            while (true) {
                val frame = androidx.compose.runtime.withFrameNanos { it }
                hmd?.latestData?.hmdPose?.let {
                    transform.setPosition(it.position)
                    transform.setQuaternion(it.rotation)
                    if (!menuPointerHeld.get()) roomForeground?.update(frame, hudOccluders, roomPads, roomPanel, modalOpen())
                    roomForeground?.quietHud(frame, roomPads, roomPanel,
                        padsAllowed = ready.value && canNavigate(),
                        clock = card == RoomCard.CLOCK, panelAllowed = card != RoomCard.HIDDEN,
                        navigating = roomMotion.isNavigating,
                        interacting = SystemClock.uptimeMillis()<hudRestoreUntil || roomMotion.input.padHeld || modalOpen() || card !in listOf(RoomCard.CLOCK, RoomCard.HIDDEN))
                    worldSkyEntity?.components?.get(TransformComponent::class.java)?.apply {
                        setPosition(it.position)
                        courtyard?.let { world -> setQuaternion(world.convertRotationTo(com.pico.spatial.core.math.Quat.identity(), null)) }
                    }
                }
            }
        }
        LaunchedEffect(ready.value, worldActor, roundId) {
            val actor = worldActor ?: return@LaunchedEffect
            val garden = courtyard ?: return@LaunchedEffect
            val floor = terrain ?: return@LaunchedEffect
            if (ready.value) driveWorldActor(sticks, actor, floor, worldDestination, infoOf(figure), garden, worldWearables, swimWake, valleyCattle?.contacts,
                { hmd?.latestData?.hmdPose }, { round.phase == RoundPhase.PLAYING && (!WorldVerification.active || WorldVerification.route) }, { i -> catchSpark(i, actor) }, { backToRoom() })
        }
        LaunchedEffect(ready.value, worldActor) {
            val root = refs.root ?: return@LaunchedEffect
            val garden = courtyard ?: return@LaunchedEffect
            val actor = worldActor ?: return@LaunchedEffect
            if (ready.value) followWorldActor(root, garden, actor, terrain ?: return@LaunchedEffect, { hmd?.latestData?.hmdPose },
                sticks, figure, walker = { worldDestination?.walker }, round = { roundId },
                onFramed = { entry.reached(100) }) { cameraFacing ->
                val phase = round.phase
                val playing = phase == RoundPhase.PLAYING
                val intro = phase == RoundPhase.INTRO
                val panel = hudPanels[if (playing) "gameMenu" else "worldModal"]
                if (panel != null) {
                    val width = if (playing) .68f else if (intro) 1.05f else 1.20f
                    val dpWidth = if (playing) 280 else if (intro) WORLD_WELCOME_DP else WORLD_PANEL_DP
                    val height = when (phase) {
                        RoundPhase.INTRO -> ACTOR_HEIGHT + .12f + width * welcomeHeightToWidth / 2f
                        RoundPhase.PLAYING -> ACTOR_HEIGHT + .46f
                        else -> ACTOR_HEIGHT + .12f + width * (480f / WORLD_PANEL_DP) / 2f
                    }
                    val rig = actor.components[TransformComponent::class.java] ?: return@followWorldActor
                    val pose = characterCardPose(rig.quaternion, rig.scaleVector.x, height, cameraFacing)
                    // The native attachment renders on the scene root. Its pose is anchored on the rig.
                    val scale = width / converter.dpToLength(dpWidth.dp, LengthUnit.Meters)
                    panel.components[TransformComponent::class.java]?.apply {
                        setPosition(actor.convertPositionTo(pose.position, root))
                        setQuaternion(actor.convertRotationTo(pose.rotation, root))
                        setScaleVector(Vector3(scale, scale, scale))
                    }
                }
            }
        }
        if (scene == Scene.WORLD) LaunchedEffect(ready.value) {
            if (!ready.value) return@LaunchedEffect
            val floor = terrain ?: return@LaunchedEffect
            var t = 0f
            while (true) {
                if (round.phase != RoundPhase.PLAYING) { delay(50); continue }
                for (i in 0 until WORLD_PICKUPS) if (i !in caught) refs.sparks[i]?.let { s ->
                    val h = floor.pickupPositions[i]
                    s.place(h.x, h.y + sin(t * 1.6f + i * 2f) * 0.025f, h.z,
                        1f + sin(t * 3f + i) * 0.06f, yaw = pickupYaw(figure,i))
                }
                t += 0.04f
                delay(40)
            }
        }
    }
}

private fun Entity.setSplatPerformanceMode(enabled: Boolean) {
    components[com.pico.spatial.core.ecs.GaussianSplattingComponent::class.java]?.enablePerformanceMode = enabled
    getChildren().forEach { it.setSplatPerformanceMode(enabled) }
}

/** Prop GLBs keep their exported node offset/rotation; wrap them so placing the holder doesn't overwrite it. */
private suspend fun loadProp(path: String): Entity {
    val model = Entity.loadSuspend(path)
    return Entity().apply { components.set(TransformComponent()); addChild(model) }
}

private fun Entity.scaleF(): Float = components[TransformComponent::class.java]?.scaleVector?.x ?: 1f
private fun Entity.yawDeg(): Float = components[TransformComponent::class.java]?.eulerAngles?.yaw ?: 0f

@Composable
private fun Chip(text: String, color: Color, size: Int) {
    Row(Modifier.background(PanelBack, RoundedCornerShape(40.dp)).padding(horizontal = 22.dp, vertical = 8.dp)) {
        Text(text, fontSize = size.sp, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun MachinePanel(
    step: Step, coins: Int, freeCoinReady: Boolean, dailyUsed: Boolean, firstCharacterPending: Boolean,
    prize: DrawPrize?, lastAccessoryMessage: String?,
    onCoin: () -> Unit, onFreeCoin: () -> Unit, onCrank: () -> Unit,
    onOpen: () -> Unit, onExchange: () -> Unit,
) {
    ActionCard(width = if (dailyUsed && step == Step.COIN) 368 else 320) {
        Text("Daily Draw", fontSize = 27.sp, fontWeight = FontWeight.Bold, color = Color.White)
        if (step == Step.COIN && lastAccessoryMessage != null) {
            Text(lastAccessoryMessage, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Gold)
            Text("Find it in Add accessories on any collectible.", fontSize = 17.sp, color = Cream)
        }
        val packageName = if (prize is DrawPrize.Figure) "blind box" else "capsule"
        val hint = when (step) {
            Step.COIN -> if (firstCharacterPending) "Keep drawing until you get your first character. Free coins are available until then."
                         else if (dailyUsed) "Sorry, you've used up your daily draw. Come back tomorrow or exchange for an extra draw!"
                         else if (coins > 0) "Draw a Slop blind box or an accessory capsule" else "Earn coins by completing a world round"
            Step.CRANK -> "Press the highlighted crank to stop the draw"
            Step.DROP -> "Dispensing your $packageName…"
            Step.BOX -> "Your $packageName is in the tray"
        }
        Text(hint, fontSize = 19.sp, color = Color.White)
        when (step) {
            Step.COIN -> {
                if (dailyUsed) {
                    CardAction("Exchange 20 coins", primary = true, enabled = coins >= EXTRA_DRAW_COST, action = onExchange)
                } else {
                    CardAction("Use 1 coin", primary = true, enabled = coins >= 1, action = onCoin)
                    if (freeCoinReady) CardAction(if (firstCharacterPending) "Get a free coin" else "Daily free coin", action = onFreeCoin)
                }
            }
            Step.CRANK -> CardAction("Press to stop", primary = true, action = onCrank)
            Step.BOX -> CardAction(if (prize is DrawPrize.Figure) "Open box" else "Open capsule", primary = true, action = onOpen)
            Step.DROP -> Unit
        }
    }
}
