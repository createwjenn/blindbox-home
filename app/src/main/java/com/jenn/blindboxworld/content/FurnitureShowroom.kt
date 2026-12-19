package com.jenn.blindboxworld.content

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.PointLightComponent
import com.pico.spatial.core.ecs.GroundShadowComponent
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

/** Contact shadows belong to mesh descendants, not just imported group roots. */
private fun showroomShadows(entity: Entity, caster: Boolean) {
    if (entity.components[ModelComponent::class.java]?.mesh != null) {
        entity.components.set(GroundShadowComponent(castsShadowEnabled=caster, receivesShadowEnabled=!caster))
    }
    entity.getChildren().forEach { showroomShadows(it,caster) }
}

internal data class ShopDisplay(val id: String, val x: Float, val y: Float, val z: Float, val yaw: Float)
internal fun showroomDisplays(items: List<Furnishing>): List<ShopDisplay> {
    var small = 0; var large = 0; var art = 0
    return items.mapNotNull { item ->
        when {
            item.wall -> { val i=art++; ShopDisplay(item.id,-3.6f+(i%6)*1.4f,1.5f,-7.8f,0f) }
            item.height < .74f && item.width < .65f && item.depth < .65f -> {
                val i=small++; if(i>=36) return@mapNotNull null; val z=-5.96f+(i%12)*.98f
                ShopDisplay(item.id,-5.12f+.18f*sin(z*.64f)+.10f*sin(z*1.2f),.408f+(i/12)*.8f,z,90f)
            }
            else -> {
                val i=large++; if(i>=12) return@mapNotNull null; val row=i/6; val z=-5.8f+(i%6)*2.1f
                ShopDisplay(item.id,4.6f-row*1.9f,0f,z,-90f)
            }
        }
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
        if (!ready || busy) return false
        val display = displays.firstOrNull { it.id == id }
        val r = root ?: return false
        val pose = hmd?.latestData?.hmdPose
        if (selected == null) {
            browsingView = pose?.let {
                val at = r.convertPositionFrom(it.position,null)
                LoftView(at.x,at.y,at.z,it.headingDegrees()-rootYaw)
            }
            browsingCatalogue = catalogue
        }
        catalogue = false
        if (display == null || pose == null) {
            selected = id
            return true
        }
        val item = furnishing.pieces.getValue(id)
        val eye = r.convertPositionFrom(pose.position,null)
        val distance = maxOf(if (display.x < -4.35f) 1.85f else 1.25f,item.width*1.35f,item.depth*.6f+1.1f,item.height)
        val views = sequence {
            for (offset in listOf(0f,-15f,15f,-30f,30f,-50f,50f,-70f,70f))
                for (radius in listOf(distance,distance+.45f,distance*.8f,distance+.95f)) {
                    val yaw = display.yaw + offset
                    val (dx,dz) = rotY(0f,radius,yaw)
                    val x = display.x+dx
                    val z = display.z+dz
                    if (clearFloor(x,z)) yield(LoftView(x,(display.y+item.height*.5f).coerceIn(.65f,2.2f),z,yaw))
                }
        }
        val view = views.firstOrNull { v ->
            val start = r.convertPositionTo(Vector3(v.x,v.y,v.z),null)
            val end = r.convertPositionTo(Vector3(display.x,display.y+item.height*.5f,display.z),null)
            val ray = end-start
            val hit = r.scene?.rayCast(start,ray.normalize(),ray.length()+.05f,
                com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.NEAREST,
                com.pico.spatial.core.ecs.simulation.CollisionGroup(com.pico.spatial.core.ecs.simulation.CollisionGroup.COLLISION_GROUP_ALL))
                ?.results?.firstOrNull()?.entity
            hit == null || hit.tagged("shopItem:")?.getName() == "shopItem:$id"
        } ?: views.firstOrNull() ?: LoftView(eye.x,eye.y,eye.z,
            Math.toDegrees(atan2(eye.x-display.x,eye.z-display.z).toDouble()).toFloat())
        busy = true
        scope.launch {
            fade(true)
            rootYaw = r.alignView(view,hmd?.latestData?.hmdPose)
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
    DisposableEffect(Unit) { onDispose { disposed=true;root?.releaseScene();headRoot?.releaseScene();objects.clear() } }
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
        while (true) {
            withFrameNanos { }
            val pose = hmd?.latestData?.hmdPose ?: continue
            val eye = r.convertPositionFrom(pose.position, null)
            val yaw = pose.headingDegrees() - rootYaw
            val productCard = selected != null && !catalogue && failure == null
            val side = if (productCard) .36f else if (showDetail) 0f else .91f
            val (dx,dz) = rotY(side, if (productCard) -1.33f else -2.1f, yaw)
            val width = if (catalogue) PICKER_WIDTH_DP else 280
            val metres = if (productCard) .46f else if (catalogue) 1.45f else .68f
            // The curved shelf and its fins extend to x=-4.41. Keep even the
            // near corner of a turned card on the aisle side of that edge.
            val x = if (productCard) maxOf(eye.x+dx,-4.35f+metres*.5f) else eye.x+dx
            val z = eye.z+dz
            val panelYaw = if (productCard)
                Math.toDegrees(atan2(eye.x-x,eye.z-z).toDouble()).toFloat() else yaw
            panel.place(x, eye.y - .12f, z,
                metres / converter.dpToLength(width.dp, LengthUnit.Meters), yaw = panelYaw)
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
                Text("Furniture shop", color = Cream, fontSize = 22.sp)
                ShopCoinTitle(balance)
                CardAction("Full catalogue") { if (!busy) catalogue = true }
                CardAction("Return to home") { leave() }
            }
        }
        shopPanel("shopDetail") {
            if (failure != null) ActionCard(280) {
                Text(failure!!, color = Cream)
                CardAction("Return to home") { leave() }
            } else if (catalogue) {
                RoomLibrary(furnishing, balance, unlockedAccessories, null, onClose = { catalogue = false },
                    onBuy = { select(it) })
            } else selected?.let { id -> furnishing.pieces[id]?.let { item ->
                val copies = furnishing.ownedCopies(item)
                val stored = copies.firstOrNull { it.id !in furnishing.placedIds }
                val price = furnishing.buyPrice(item)
                val forSale = item.category != "art" || id in furnishing.sold
                ActionCard(280) {
                    Text(item.title, color = Cream, fontSize = 22.sp)
                    if (forSale) {
                        ShopCoinTitle(price)
                        CardAction(if (copies.isEmpty()) "Purchase" else "Buy another", primary = true,
                            enabled = balance >= price) { leave(id, purchase = true) }
                        if (balance < price) Text("You need ${price - balance} more " +
                            if (price - balance == 1) "coin" else "coins", color = Cream)
                    }
                    if (stored != null) CardAction("Place owned copy") { leave(stored.id) }
                    else copies.firstOrNull()?.let { copy ->
                        CardAction("Move owned item") { leave(copy.id) }
                    }
                    CardAction("Step back") { stepBack() }
                    CardAction("Keep browsing") { selected = null }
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
            showroomShadows(shell,caster=false)
            for (display in displays) {
                val item=furnishing.pieces.getValue(display.id)
                val model=Entity.loadSuspend("asset://shop/items/${item.id}.glb")
                if(disposed) { model.releaseScene();return@SpatialView }
                val holder=Entity().apply { components.set(TransformComponent());setName("shopItem:${item.id}") }
                r.addChild(holder);holder.addChild(model)
                // Normalize the imported pivot using its actual local visual bounds; never resize merchandise.
                val bounds=model.getVisualBounds(holder,recursive=true,enabledOnly=false)
                model.place(-bounds.center.x,-bounds.min.y,-bounds.center.z)
                holder.place(display.x,display.y,display.z,yaw=display.yaw)
                showroomShadows(model,caster=true)
                val size=bounds.max-bounds.min
                holder.makeTappable(Vector3(max(.08f,size.x),max(.08f,size.y),max(.06f,size.z)),size.y/2)
                holder.components.set(AccessibilityComponent(item.title,if(furnishing.own(item.id)) "Owned" else "${furnishing.buyPrice(item)} coins").apply { isAccessibilityElement=true })
                content.setAccessibilityActions(holder,"shop.product.${item.id}") { onClick("Inspect furniture") { selected == null && !catalogue && select(item.id) } }
                objects[item.id]=holder
                if(display.y<.1f && item.category!="rug") {
                    val b=holder.getVisualBounds(r,recursive=true,enabledOnly=false);occupied.add(b.min to b.max)
                }
            }
            val floor=Entity().apply { components.set(TransformComponent());setName("shopFloor");makeTappable(Vector3(11.5f,.025f,15.5f),-.02f) }
            r.addChild(floor)
            floor.components.set(AccessibilityComponent("Showroom floor", "Fade travel to clear floor").apply { isAccessibilityElement=true })
            content.setAccessibilityActions(floor,"shop.floor") { onClick("Return to the open centre") { travel(0f,2f) } }
            // Keep the shelf lights on the aisle side of the merchandise; roughness/normal textures stay on the materials.
            for(z in listOf(-5f,-1.5f,2f,5.5f)) {
                val light=Entity().apply { components.set(TransformComponent());place(-3.25f,2.45f,z);components.set(PointLightComponent(Color4(1f,.86f,.67f,1f),220f,4.5f)) }
                r.addChild(light)
            }
            for(z in listOf(-5f,0f,5f)) r.addChild(Entity().apply {
                components.set(TransformComponent());place(2f,4.6f,z);components.set(PointLightComponent(Color4(1f,.94f,.83f,1f),480f,8f))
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
    Text("$amount $unit", color = Cream, fontWeight = FontWeight.Bold, fontSize = 46.sp)
}
