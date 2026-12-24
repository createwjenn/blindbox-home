package com.jenn.blindboxworld.content

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.PointLightComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlin.math.*

internal data class ShopDisplay(val id: String, val x: Float, val y: Float, val z: Float, val yaw: Float)
internal fun showroomDisplays(items: List<Furnishing>): List<ShopDisplay> {
    var small = 0; var large = 0; var art = 0
    return items.mapNotNull { item ->
        when {
            item.wall -> { val i=art++; ShopDisplay(item.id,-3.6f+(i%6)*1.15f,1.5f,-7.8f,0f) }
            item.height < .74f && item.width < .65f && item.depth < .65f -> {
                val i=small++; if(i>=36) return@mapNotNull null; val z=-5.96f+(i%12)*.98f
                ShopDisplay(item.id,-5.12f+.18f*sin(z*.64f)+.10f*sin(z*1.2f),.408f+(i/12)*.8f,z,90f)
            }
            else -> {
                val i=large++; if(i>=12) return@mapNotNull null; val row=i/6; val z=-5.8f+(i%6)*2.1f
                ShopDisplay(item.id,4.6f-row*3.6f,0f,z,-90f)
            }
        }
    }
}

// Bound the entire panel from both eyes, including long titles, the insufficient
// funds message, top close control and bottom exit action. Move it closer at constant angular size
// when a neighbouring display, shelf or wall would intercept a corner.
internal fun shopPanelPlacement(eye: Vector3, heading: Float, blockers: List<HudOccluder>,
                               item: Furnishing?, catalogue: Boolean = false): FurnitureControl {
    val product = item != null
    // Keep the bottom of the card above the pattern on a floor display.
    val rise = if (item?.family == "rug") .17f else -.06f
    val distance = if (product) 1.28f else 2.1f
    val radius = when { product -> .57f; catalogue -> .92f; else -> .62f }
    val offsets = when {
        product -> listOf(-23f, 23f, -30f, 30f, -16f, 16f, 0f)
        catalogue -> listOf(0f, -15f, 15f, -30f, 30f)
        else -> listOf(-24f, 24f, 0f)
    }
    var best: FurnitureControl? = null
    for (angle in offsets) {
        val yaw = heading + angle
        val (dx, dz) = rotY(0f, -distance, yaw)
        val end = Vector3(eye.x+dx, eye.y+rise, eye.z+dz)
        val near = blockers.minOfOrNull { it.entry(eye,end,radius) } ?: 1f
        val scale = if (near >= 1f) 1f else near*.91f
        val p = eye + (end-eye)*scale
        val candidate = FurnitureControl(LoftView(p.x,p.y,p.z,yaw),scale)
        if (scale >= .9f) return candidate
        if (best == null || best.scale < scale) best = candidate
    }
    return requireNotNull(best)
}

internal fun shopBoundaries() = listOf(
    HudOccluder(-4.53f, 2f, 0f, .12f, 3f, 8f),  // shelf fins
    HudOccluder(5.8f, 2f, 0f, .16f, 3f, 8f),
    HudOccluder(0f, 2f, -7.94f, 6f, 3f, .10f),
    HudOccluder(0f, 2f, 7.94f, 6f, 3f, .10f),
    HudOccluder(0f, -.1f, 0f, 6f, .1f, 8f),
)

// Rows are 3.60 m apart. Keep the observer in the aisle in front of each
// display, including the rug. Only adjust distance along its local +Z axis.
internal fun inspectionView(display: ShopDisplay, item: Furnishing, boxes: Map<String, HudOccluder>,
                            clearFloor: (Float, Float) -> Boolean): LoftView? {
    val target = boxes.getValue(display.id)
    val end = Vector3(target.x, target.y, target.z)
    val floor = display.y < .1f
    val distance = when {
        item.family == "rug" -> 2.80f
        floor -> maxOf(2.45f, item.height * 1.5f, item.width * 1.6f)
        else -> maxOf(1.85f, item.width * 1.4f, item.depth * .5f + 1.45f, item.height)
    }
    val height = if (item.family == "rug") .91f else target.y.coerceIn(.96f, 2.2f)
    val radius = if (floor && item.family != "rug") hypot(target.w, target.d) else 0f
    for (step in 0..6) {
        val (dx, dz) = rotY(0f, distance - .10f * step, display.yaw)
        val view = LoftView(display.x + dx, height, display.z + dz, display.yaw)
        if (!clearFloor(view.x, view.z)) continue
        val start = Vector3(view.x, view.y, view.z)
        if (boxes.values.none { it !== target && it.entry(start, end, radius) < 1f }) return view
    }
    return null
}

// A single temporary display fills the open aisle for catalogue items without
// a permanent shelf. The standard 52 displays and their baked shadows stay put.
internal fun previewAsset(item: Furnishing) =
    when {
        item.origin != null -> "shop/loft/${item.modelId}.glb"
        item.category == "art" -> item.asset
        else -> "shop/previews/${item.modelId}.glb"
    }

internal fun previewLocation(item: Furnishing, height: Float): ShopDisplay {
    val wall = item.wall
    val pedestal = !wall && (item.tabletop || item.category in setOf("lamp", "sculpt", "vase", "plant")) &&
        height < .85f && max(item.width, item.depth) <= .85f
    val bottom = when {
        wall -> 1.55f - height/2
        pedestal -> .84f
        else -> .003f
    }
    return if (wall) ShopDisplay(item.id, 2.48f, bottom, -7.78f, 0f)
        else ShopDisplay(item.id, -1.85f, bottom, -3.55f, 0f)
}

private class ProductPreview(root: Entity, model: Entity, item: Furnishing) {
    private val holder = Entity().apply { components.set(TransformComponent()) }
    private var plinth: PreviewPlinth? = null
    val bounds: HudOccluder
    val view: LoftView

    init {
        try {
            root.addChild(holder)
            holder.addChild(model)
            // Originals keep their loft orientation in their authored vertices.
            val turn = when (item.modelId) {
                "sideboard" -> -90f
                "chair-c", "chair-d" -> 180f
                else -> -item.baseYaw
            }
            model.place(0f,0f,0f,yaw = turn)
            val box = model.getVisualBounds(holder,recursive=true,enabledOnly=false)
            val size = box.size
            model.place(-box.center.x, -box.min.y, -box.center.z, yaw = turn)
            val at = previewLocation(item, size.y)
            holder.place(at.x, at.y, at.z)
            if (!item.wall && at.y > .1f) plinth = PreviewPlinth(holder, at.y)
            bounds = HudOccluder(at.x, at.y + size.y/2, at.z, size.x/2, size.y/2, size.z/2)
            val distance = when {
                item.wall -> maxOf(1.95f, size.x*1.95f, size.y*1.65f)
                plinth != null -> 1.85f
                else -> maxOf(2.60f, size.z/2 + 2.15f, 1.7f*size.x, size.y*1.45f)
            }
            view = LoftView(at.x, (at.y + size.y/2).coerceIn(.96f,1.65f), at.z + distance, 0f)
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    fun close() {
        holder.releaseScene()
        plinth?.close()
    }
}

private class PreviewPlinth(parent: Entity, height: Float) {
    private val mesh = MeshResource.createBox(Vector3(.94f, height, .94f), .02f)
    private val material = glowMaterial(Color4(.58f,.50f,.40f,1f))
    init {
        parent.addChild(Entity().apply {
            components.set(TransformComponent())
            components.set(ModelComponent(mesh,material))
            place(0f,-height/2,0f)
        })
    }
    fun close() { mesh.close(); material.close() }
}

// Keep the collision and accessibility holder alive across level-of-detail changes.
private class DisplayDetail(val display: ShopDisplay, private val holder: Entity,
                            private val proxy: Entity) {
    private var full: Entity? = null
    private var detailed = false

    suspend fun update(eye: Vector3, selected: String?) {
        val dx = display.x-eye.x
        val dz = display.z-eye.z
        val squared = dx*dx + dz*dz
        val threshold = if (detailed) 4.8f else 4.1f
        val near = display.id == selected || squared <= threshold*threshold
        if (!near && squared > 6.5f*6.5f) {
            full?.releaseScene()
            full = null
        }
        if (near == detailed) return
        if (near && full == null) {
            val model = try {
                Entity.loadSuspend("asset://shop/items/${display.id}.glb")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                Log.w("FurnitureShowroom", "Keeping preview for ${display.id}", failure)
                return
            }
            if (!holder.valid) { model.releaseScene(); return }
            val at = proxy.pos()
            model.place(at.x,at.y,at.z)
            holder.addChild(model)
            full = model
        }
        detailed = near
        full?.enabled = near
        proxy.enabled = !near
    }
}

@Composable
internal fun FurnitureShowroom(hmd: HMDTrackingProvider?, pointer: PlacementPointer, furnishing: RoomFurnishing, balance: Int,
                                unlockedAccessories: Set<String>, onLeave: () -> Unit, onChoose: (String, Boolean) -> Boolean) {
    var shopContent by remember { mutableStateOf<com.pico.spatial.core.container.SpatialViewContent?>(null) }
    var rootYaw by remember { mutableFloatStateOf(0f) }
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val converter=LocalPhysicalLengthConverter.current
    val displays=remember(furnishing) { showroomDisplays(furnishing.catalogue) }
    var root by remember { mutableStateOf<Entity?>(null) }
    var headRoot by remember { mutableStateOf<Entity?>(null) }
    var curtain by remember { mutableStateOf<Entity?>(null) }
    var shopping by remember { mutableStateOf<Entity?>(null) }
    var detail by remember { mutableStateOf<Entity?>(null) }
    var catalogue by remember { mutableStateOf(false) }
    val cataloguePosition = remember { CataloguePosition() }
    var preview by remember { mutableStateOf<ProductPreview?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var browsingView by remember { mutableStateOf<LoftView?>(null) }
    var browsingCatalogue by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var ready by remember { mutableStateOf(false) }
    var walking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var disposed by remember { mutableStateOf(false) }
    val currentChoose by rememberUpdatedState(onChoose)
    val currentLeave by rememberUpdatedState(onLeave)
    val objects=remember { mutableMapOf<String,Entity>() }
    val displayBounds = remember { mutableMapOf<String, HudOccluder>() }
    val boundaries = remember { shopBoundaries() }
    val levels = remember { mutableListOf<DisplayDetail>() }
    val occupied=remember { mutableListOf<Pair<Vector3,Vector3>>() }
    suspend fun fade(out: Boolean) {
        val mask=curtain ?: return
        mask.enabled=true
        for (i in 0..12) { if (!mask.valid) return; mask.setOpacity(if(out) i/12f else 1-i/12f);delay(20) }
        if(!out && mask.valid) mask.enabled=false
    }
    fun leave(id: String? = null, purchase: Boolean = false) {
        if(busy && failure==null) return
        busy=true
        scope.launch {
            fade(true)
            if(id==null || currentChoose(id, purchase)) currentLeave()
            else { busy=false;fade(false) }
        }
    }
    val gazeFloor = remember { GroundHover() }
    val panelInput = remember { PanelInput() }
    var pressedFloor by remember { mutableStateOf<GroundPress?>(null) }
    fun clearFloor(x: Float, z: Float) = x in -4.35f..5.25f && z in -7.1f..7.0f &&
        occupied.none { (a,b) -> x in (a.x-.22f)..(b.x+.22f) && z in (a.z-.22f)..(b.z+.22f) }

    fun select(id: String): Boolean {
        if (!ready || busy || selected != null) return false
        val item = furnishing.pieces[id] ?: return false
        val display = displays.firstOrNull { it.id == id }
        val view = display?.let { inspectionView(it, item, displayBounds, ::clearFloor) }
        val r = root ?: return false
        val pose = hmd?.latestData?.hmdPose ?: return false
        val eye = r.convertPositionFrom(pose.position,null)
        browsingView = LoftView(eye.x,eye.y,eye.z,pose.headingDegrees()-rootYaw)
        browsingCatalogue = catalogue
        previewError = null
        busy = true
        catalogue = false
        if (view == null) {
            scope.launch {
                fade(true)
                try {
                    val asset = if (display == null) previewAsset(item) else "shop/items/$id.glb"
                    val model = Entity.loadSuspend("asset://$asset")
                    if (disposed || !r.valid) { model.releaseScene(); return@launch }
                    val product = ProductPreview(r, model, item)
                    preview = product
                    rootYaw = r.alignView(product.view,hmd?.latestData?.hmdPose ?: pose)
                    selected = id
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    Log.e("FurnitureShowroom", "Could not preview $id", error)
                    preview?.close()
                    preview = null
                    previewError = "This product could not load. Choose another item or try again."
                    catalogue = true
                }
                fade(false)
                busy = false
            }
            return true
        }
        scope.launch {
            fade(true)
            rootYaw = r.alignView(view,hmd?.latestData?.hmdPose ?: pose)
            selected = id
            fade(false)
            busy = false
        }
        return true
    }
    fun stepBack() {
        if (busy || selected == null) return
        val r = root ?: return
        val view = browsingView
        val restoreCatalogue = browsingCatalogue
        busy = true
        scope.launch {
            if (view != null) {
                fade(true)
                rootYaw = r.alignView(view,hmd?.latestData?.hmdPose)
            }
            preview?.close()
            preview = null
            selected = null
            catalogue = restoreCatalogue
            browsingView = null
            if (view != null) fade(false)
            busy = false
        }
    }
    fun travel(x: Float,z: Float): Boolean {
        if (!ready || busy || selected != null || catalogue || !clearFloor(x,z)) return false
        val r = root ?: return false
        val pose = hmd?.latestData?.hmdPose ?: return false
        val eye = r.convertPositionFrom(pose.position,null)
        val heading = pose.headingDegrees()-rootYaw
        busy=true
        selected=null
        catalogue=false
        scope.launch {
            val distance = hypot(x-eye.x,z-eye.z)
            val steps = ceil(distance/.12f).toInt().coerceAtLeast(1)
            val direct = (1..steps).all { i ->
                val t = i.toFloat()/steps
                clearFloor(eye.x+(x-eye.x)*t,eye.z+(z-eye.z)*t)
            }
            if (direct) {
                walking = true
                val start = withFrameNanos { it }
                val duration = (distance/2.2f).coerceIn(.25f,3f)
                do {
                    val t = ((withFrameNanos { it }-start)/1e9f/duration).coerceIn(0f,1f)
                    val u = t*t*(3f-2f*t)
                    // Keep the yaw accumulated by the turn loop while walking.
                    val live = hmd?.latestData?.hmdPose ?: pose
                    r.alignView(LoftView(eye.x+(x-eye.x)*u, eye.y+(1.55f-eye.y)*u, eye.z+(z-eye.z)*u,
                        live.headingDegrees()-rootYaw), live)
                } while(t < 1f)
                walking = false
            } else {
                fade(true)
                rootYaw=r.alignView(LoftView(x,1.55f,z,heading),hmd?.latestData?.hmdPose)
                fade(false)
            }
            busy=false
        }
        return true
    }
    // While a card owns input, avoid washing out neighbouring finishes with a
    // controller hover highlight. Keep the hit volumes for camera clearance.
    DisposableEffect(ready, selected != null || catalogue) {
        val muted = ready && (selected != null || catalogue)
        if (muted) for (holder in objects.values) {
            if (holder.valid) holder.components.remove(HoverEffectComponent::class.java)
        }
        onDispose {
            if (muted && !disposed) for (holder in objects.values) {
                if (holder.valid) holder.components.set(HoverEffectComponent())
            }
        }
    }
    // Stream only the nearby heavy meshes, independently of the input loop.
    LaunchedEffect(root,ready,selected) {
        val r = root ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        val focus = selected
        val ordered = levels.sortedBy { it.display.id != focus }
        while (r.valid) {
            hmd?.latestData?.hmdPose?.let { pose ->
                val eye = r.convertPositionFrom(pose.position,null)
                for (level in ordered) {
                    if (!r.valid) return@LaunchedEffect
                    level.update(eye,focus)
                }
            }
            delay(120)
        }
    }
    LaunchedEffect(root,ready) {
        val r = root ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        val latch = PointTurnLatch()
        var previous = withFrameNanos { it }
        val target = GazeTarget(r)
        val input = CourtyardInput()
        val provider = runCatching { com.pico.spatial.tracking.controller.ControllerTrackingProvider() }.getOrNull()
        try {
            runCatching {
                provider?.addControllerActionListener(input)
                provider?.start()
            }
            while(true) withFrameNanos { frame ->
                val dt=((frame-previous)*1e-9f).coerceIn(0f,.05f)
                previous=frame
                val head=hmd?.latestData?.hmdPose
                if (input.takeExit() && !busy) {
                    when {
                        selected != null -> stepBack()
                        catalogue -> catalogue = false
                        else -> leave()
                    }
                }
                val free = (!busy || walking) && selected == null && !catalogue && !panelInput.held && head != null
                val direction = if (free) pointer.pointingSide(head) else 0
                pointer.turnCue = direction
                val side = latch.sample(direction, frame/1_000_000)
                val step = if (free) worldTurn(input.sample(), side, dt) else 0f
                if (step != 0f && head != null) {
                    val eye=r.convertPositionFrom(head.position,null)
                    rootYaw=r.alignView(LoftView(eye.x,eye.y,eye.z,head.headingDegrees()-rootYaw-step),head)
                }
                val contact = target.update(pointer.gazeRay(),hmd?.latestData?.hmdPose,true,!busy && selected == null && !catalogue)
                if(contact == null) gazeFloor.clear() else gazeFloor.show(contact)
            }
        } finally {
            runCatching { provider?.removeControllerActionListener(input) }
            runCatching { provider?.stop() }
            input.clear()
            pointer.turnCue = 0
            gazeFloor.clear()
            target.dispose()
        }
    }
    LaunchedEffect(ready,root,headRoot) {
        val layer=headRoot ?: return@LaunchedEffect
        val frame=root ?: return@LaunchedEffect
        if(ready) motionVignette(layer, frame, moving = { walking }) { pointer.turnCue }
    }
    DisposableEffect(Unit) { onDispose { disposed=true;preview?.close();root?.releaseScene();headRoot?.releaseScene();objects.clear() } }
    LaunchedEffect(Unit) {
        while(true) withFrameNanos {
            hmd?.latestData?.hmdPose?.let { pose ->
                headRoot?.components?.get(TransformComponent::class.java)?.apply { setPosition(pose.position);setQuaternion(pose.rotation) }
            }
        }
    }
    // Place the active card once per view, so looking and pinching do not move it.
    LaunchedEffect(shopping, detail, selected, catalogue, failure, busy, ready) {
        val showDetail = selected != null || catalogue || failure != null
        shopping?.enabled = false
        detail?.enabled = false
        if (busy || (!ready && failure == null)) return@LaunchedEffect
        val panel = (if (showDetail) detail else shopping) ?: return@LaunchedEffect
        val r = root ?: return@LaunchedEffect
        // Reattach the native surface after it has composed its current controls.
        // In particular the initial shop controls were registered behind the loading curtain.
        panel.removeFromParent()
        withFrameNanos { }
        withFrameNanos { }
        r.addChild(panel)
        while (true) {
            withFrameNanos { }
            val pose = hmd?.latestData?.hmdPose ?: continue
            val eye = r.convertPositionFrom(pose.position, null)
            val yaw = pose.headingDegrees() - rootYaw
            val productCard = selected != null && !catalogue && failure == null
            val blockers = boundaries + displayBounds.values
            val obstacles = preview?.let { blockers + it.bounds } ?: blockers
            val item = if (productCard) selected?.let { furnishing.pieces[it] } else null
            val placement = shopPanelPlacement(eye, yaw, obstacles, item, catalogue)
            val width = if (catalogue) PICKER_WIDTH_DP else 280
            val metres = if (productCard) .46f else if (catalogue) 1.45f else .68f
            val at = placement.view
            panel.place(at.x, at.y, at.z, metres * placement.scale /
                converter.dpToLength(width.dp, LengthUnit.Meters), yaw = at.heading)
            panel.enabled = true
            break
        }
    }
    SpatialView(modifier=Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                if (event.changes.any { it.pressed && !it.previousPressed }) pressedFloor = gazeFloor.current()
            }
        }
    }.pointerInput(Unit) {
        detectSpatialTapGesture(context,targetedToEntity=TargetEntity.any { e ->
            e.tagged("shopItem:")!=null || e.tagged("shopFloor")!=null
        }) { event ->
            val hit=event.targetEntity ?: return@detectSpatialTapGesture
            if (selected != null || catalogue || busy || !panelInput.claimTap(android.os.SystemClock.uptimeMillis())) {
                pressedFloor = null
                return@detectSpatialTapGesture
            }
            val id=hit.tagged("shopItem:")?.getName()?.substringAfter(':')
            if(id!=null) select(id)
            else root?.let { r ->
                val point = pressedFloor?.hit ?: gazeFloor.current()?.hit ?:
                    shopContent?.localHitPosition(Vector3(event.position.x,event.position.y,event.position.z),r)
                pressedFloor = null
                point?.let { travel(it.x,it.z) }
            }
        }
    },attachments={
        AttachmentPanel("shopCurtain") { TravelCurtain() }
        fun shopPanel(id: String, body: @Composable () -> Unit) = AttachmentPanel(id) {
            androidx.compose.foundation.layout.Box(Modifier.trackPanelPress(panelInput, id)) { body() }
        }
        shopPanel("shopExit") {
            ActionCard(280) {
                Text("Furniture shop", color = Color.Black, fontSize = 22.sp)
                ShopCoinTitle(balance)
                CardAction("Full catalogue", primary = true) { if (!busy) catalogue = true }
                CardAction("Return to home") { leave() }
            }
        }
        shopPanel("shopDetail") {
            if (failure != null) ActionCard(280) {
                Text(failure!!, color = Color.Black)
                CardAction("Return to home") { leave() }
            } else if (catalogue) {
                RoomLibrary(furnishing, balance, unlockedAccessories, null, onClose = { catalogue = false },
                    catalogue = cataloguePosition, notice = previewError,
                    onSelect = { if (catalogue) select(it) })
            } else selected?.let { id -> furnishing.pieces[id]?.let { item ->
                val copies = furnishing.ownedCopies(item)
                val stored = copies.firstOrNull { it.id !in furnishing.placedIds }
                val price = furnishing.buyPrice(item)
                val forSale = item.category != "art" || id in furnishing.sold
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    RoomMenuClose(::stepBack)
                    ActionCard(280) {
                        Text(item.title, color = Color.Black, fontSize = 22.sp)
                        if (forSale) {
                            ShopCoinTitle(price)
                            CardAction(if (copies.isEmpty()) "Purchase" else "Buy another", primary = true,
                                enabled = balance >= price) { leave(id, purchase = true) }
                            if (balance < price) Text("You need ${price - balance} more " +
                                if (price - balance == 1) "coin" else "coins", color = Color.Black)
                        }
                        if (!forSale && copies.isEmpty()) Text("Win this world to unlock its painting.", color = Color.Black)
                        if (stored != null) CardAction("Place owned copy") { leave(stored.id) }
                        else copies.firstOrNull()?.let { copy ->
                            CardAction("Move owned item") { leave(copy.id) }
                        }
                        CardAction("Exit shop") { leave() }
                    }
                }
            } }
        }
    },initial={content,panels ->
        if(disposed || root!=null) return@SpatialView
        shopContent=content
        val r=Entity().apply { components.set(TransformComponent());setName("furnitureShowroom") }
        root=r;content.addEntity(r)
        val head=Entity().apply { components.set(TransformComponent()) };headRoot=head;content.addEntity(head)
        hmd?.latestData?.hmdPose?.let { pose -> head.components[TransformComponent::class.java]?.apply { setPosition(pose.position);setQuaternion(pose.rotation) } }
        panels.entity("shopCurtain")?.let { it.place(0f,0f,-.5f,3f/converter.dpToLength(1024.dp,LengthUnit.Meters));head.addChild(it);curtain=it }
        panels.entity("shopExit")?.let {
            r.addChild(it);it.enabled=false;shopping=it
            it.components.set(AccessibilityComponent("Furniture showroom","Return home and coin balance").apply { isAccessibilityElement=true })
            content.setAccessibilityActions(it,"shop.controls") { }
        }
        panels.entity("shopDetail")?.let {
            r.addChild(it);it.enabled=false;detail=it
            it.components.set(AccessibilityComponent("Furniture details", "Selected product").apply { isAccessibilityElement=true })
            content.setAccessibilityActions(it,"shop.details") { }
        }
        try {
            val shell=Entity.loadSuspend("asset://shop/shop-interior.glb")
            if(disposed) { shell.releaseScene();return@SpatialView }
            r.addChild(shell)
            val distantFiles = context.assets.list("shop/distant").orEmpty().toSet()
            for (display in displays) {
                val item=furnishing.pieces.getValue(display.id)
                val hasProxy = "${item.id}.glb" in distantFiles
                val folder = if (hasProxy) "distant" else "items"
                val model=Entity.loadSuspend("asset://shop/$folder/${item.id}.glb")
                if(disposed) { model.releaseScene();return@SpatialView }
                val holder=Entity().apply { components.set(TransformComponent());setName("shopItem:${item.id}") }
                r.addChild(holder);holder.addChild(model)
                // Normalize the imported pivot using its actual local visual bounds; never resize merchandise.
                val bounds=model.getVisualBounds(holder,recursive=true,enabledOnly=false)
                model.place(-bounds.center.x,-bounds.min.y,-bounds.center.z)
                holder.place(display.x,display.y,display.z,yaw=display.yaw)
                val size=bounds.max-bounds.min
                holder.makeTappable(Vector3(max(.08f,size.x),max(.08f,size.y),max(.06f,size.z)),size.y/2)
                holder.components.set(AccessibilityComponent(item.title,if(furnishing.own(item.id)) "Owned" else "${furnishing.buyPrice(item)} coins").apply { isAccessibilityElement=true })
                content.setAccessibilityActions(holder,"shop.product.${item.id}") { onClick("Inspect furniture") { selected == null && !catalogue && select(item.id) } }
                objects[item.id]=holder
                val b = holder.getVisualBounds(r, recursive=true, enabledOnly=false)
                val half = b.size * .5f
                displayBounds[item.id] = HudOccluder(b.center.x,b.center.y,b.center.z,half.x,half.y,half.z)
                if (display.y < .1f && item.category != "rug") occupied.add(b.min to b.max)
                if (hasProxy) levels.add(DisplayDetail(display,holder,model))
            }
            val floor=Entity().apply { components.set(TransformComponent());setName("shopFloor");makeTappable(Vector3(11.5f,.025f,15.5f),-.02f) }
            r.addChild(floor)
            floor.components.set(AccessibilityComponent("Showroom floor", "Fade travel to clear floor").apply { isAccessibilityElement=true })
            content.setAccessibilityActions(floor,"shop.floor") { onClick("Return to the open centre") { travel(0f,2f) } }
            // The static shadow maps are in the floor and shelf textures. These lights still illuminate reflective surfaces.
            for(z in listOf(-3.45f,3.05f)) {
                val light=Entity().apply { components.set(TransformComponent());place(-3.25f,2.45f,z);components.set(PointLightComponent(Color4(1f,.86f,.67f,1f),1000f,6.2f)) }
                r.addChild(light)
            }
            for(z in listOf(-3.5f,3.5f)) r.addChild(Entity().apply {
                components.set(TransformComponent());place(1.5f,2.95f,z);components.set(PointLightComponent(Color4(1f,.94f,.83f,1f),1750f,7.8f))
            })
            rootYaw = r.alignView(LoftView(-1.5f,1.55f,5.9f,12f),hmd?.latestData?.hmdPose)
            ready=true;fade(false);busy=false
            Log.i("FurnitureShowroom","ready: ${objects.size} products; sculpted room loaded")
        } catch(e: CancellationException) { throw e }
        catch(e: Exception) {
            Log.e("FurnitureShowroom","Cannot load showroom",e)
            failure="The showroom could not load. Return home and try again."
            curtain?.enabled=false;busy=false
        }
    })
}


@Composable
private fun ShopCoinTitle(amount: Int) {
    val unit = if (amount == 1) "coin" else "coins"
    Text("$amount $unit", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 46.sp)
}
