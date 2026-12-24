package com.jenn.blindboxworld.content

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.delay
import androidx.compose.runtime.withFrameNanos
import kotlin.math.max

private fun Entity.allNamedGroups(groups: MutableMap<String,Entity>) {
    val name=getName()
    if (name.startsWith("furnishing_")) groups[name.removePrefix("furnishing_")]=this
    else if (name.startsWith("decor:")) groups[name.substringAfter(':')]=this
    else getChildren().forEach { it.allNamedGroups(groups) }
}

private fun mountTarget(content: SpatialViewContent, holder: Entity, piece: Furnishing, choose:(String)->Boolean): Entity {
    val target=Entity().apply {
        components.set(TransformComponent())
        setName("decor:${piece.id}")
        val side=piece.baseYaw == -90f
        makeTappable(Vector3(if(side) max(.08f,piece.depth) else piece.width, max(.055f,piece.height),
            if(side) piece.width else max(.065f,piece.depth)), if(piece.wall) 0f else piece.height*.5f)
        // Furniture with an offset shade or wide crown should respond where its silhouette is visible.
        // Leave the centre of the rug available for ordinary floor walking.
        fun box(w:Float,h:Float,d:Float,x:Float,y:Float,z:Float) =
            ShapeResource.createBox(Vector3(w,h,d)).offsetByTranslation(Vector3(x,y,z))
        val shapes=when(piece.modelId) {
            "wool-rug" -> listOf(
                box(piece.width,.045f,.06f,0f,.025f,-piece.depth*.5f),
                box(piece.width,.045f,.06f,0f,.025f,piece.depth*.5f),
                box(.06f,.045f,piece.depth,-piece.width*.5f,.025f,0f),
                box(.06f,.045f,piece.depth,piece.width*.5f,.025f,0f))
            "arc-lamp" -> listOf(box(.40f,1.99f,.40f,0f,.995f,0f),box(.54f,.32f,.54f,1.33f,1.82f,0f))
            "laurel-left","laurel-right" -> listOf(box(.38f,.46f,.38f,0f,.23f,0f),box(.79f,.64f,.79f,0f,.83f,0f))
            else -> emptyList()
        }
        if(shapes.isNotEmpty()) components.set(CollisionComponent(collisionShape=shapes,physicsMaterial=PhysicsMaterialResource()))
    }
    holder.addChild(target)
    registerFurnitureAction(content,target,piece) { choose(piece.id) }
    return target
}

/** Each visible mesh gets its own pick surface, including shelf contents, thin frames and rugs. */
private fun mountMeshTargets(holder: Entity, piece: Furnishing, content: SpatialViewContent,
                             choose: (String) -> Boolean, owned: MutableList<Entity>) {
    // Thin art and scattered foliage need a continuous gaze target. Their
    // authored bounds are relative to the pivot used to move the furniture.
    if (piece.wall || piece.modelId in setOf("laurel-left", "laurel-right", "arc-lamp", "mushroom",
            "table-globe", "sofa-lamp", "orb") || piece.category in setOf("plant", "lamp", "vase", "sculpt")) {
        owned.add(mountTarget(content, holder, piece, choose))
        return
    }
    val parts = mutableListOf<Entity>()
    fun visit(node: Entity) {
        if (node.components[ModelComponent::class.java]?.mesh != null) parts.add(node)
        node.getChildren().forEach(::visit)
    }
    visit(holder)
    if (parts.isEmpty()) {
        owned.add(mountTarget(content, holder, piece, choose))
        return
    }
    // One compound pick surface lets the compositor highlight the whole object.
    // Imported meshes can have offset pivots and non-uniform scale.
    val meshShapes = parts.map { part ->
        val mesh = part.components[ModelComponent::class.java]!!.mesh!!
        val scale = part.convertScaleTo(Vector3.ONE, holder)
        val rigid = kotlin.math.abs(scale.x-1f) < .001f && kotlin.math.abs(scale.y-1f) < .001f &&
            kotlin.math.abs(scale.z-1f) < .001f
        val exact = if (rigid) runCatching {
            ShapeResource.createStaticMesh(mesh).offsetByTranslationAndRotation(
                part.convertRotationTo(com.pico.spatial.core.math.Quat(0f,0f,0f,1f), holder),
                part.convertPositionTo(Vector3.ZERO, holder))
        }.getOrNull() else null
        exact ?: part.getVisualBounds(holder, recursive = false, enabledOnly = false).let { bounds ->
            val size = bounds.max-bounds.min
            ShapeResource.createBox(Vector3(max(.01f,size.x),max(.01f,size.y),max(.01f,size.z)))
                .offsetByTranslation(bounds.center)
        }
    }
    val top = when (piece.modelId) {
        "coffee-table" -> .412f
        "dining-table" -> .785f
        else -> null
    }
    val shapes = if (top == null) meshShapes else meshShapes + ShapeResource
        .createBox(Vector3(piece.width, .07f, piece.depth))
        .offsetByTranslation(Vector3(0f, top - .035f, 0f))
    holder.components.set(CollisionComponent(collisionShape=shapes, physicsMaterial=PhysicsMaterialResource()))
    holder.components.set(InteractableComponent())
    holder.components.set(HoverEffectComponent())
    registerFurnitureAction(content, holder, piece) { choose(piece.id) }
}

private class FurnitureGlow(private val outlineOnly: Boolean = false) {
    private var white: com.pico.spatial.core.ecs.resource.UnlitMaterial? = null
    private var outline: com.pico.spatial.core.ecs.resource.UnlitMaterial? = null
    private val layers = mutableListOf<Entity>()
    private var current: Entity? = null

    fun show(holder: Entity?, eye: Vector3? = null) {
        if (holder === current) return
        layers.forEach { it.releaseScene() }
        layers.clear()
        white?.close()
        white = null
        outline?.close()
        outline = null
        current = holder
        brightness = -1f
        if (holder == null) return
        val glow = glowMaterial(Color4(.32f,.32f,.32f,1f), additive=true).apply { setDepthWrite(false) }
        white = glow
        val rim = glowMaterial(Color4.WHITE).apply {
            setCullingMode(com.pico.spatial.core.ecs.resource.MaterialCullingMode.FRONT)
            setDepthWrite(false)
        }
        outline = rim
        fun visit(part: Entity) {
            // The shell is the target. The instanced stock sits behind glass.
            when (part.getName()) {
                "navigationGlow", "mountedPrint", "globeStock" -> return
            }
            part.getChildren().forEach(::visit)
            val source = part.components[ModelComponent::class.java] ?: return
            val mesh = source.mesh ?: return
            // A glass lid or globe has no opaque front face to occlude an inverted outline.
            // Keep its transparency and outline the opaque frame and fittings.
            if (source.materials.any { it is com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial &&
                        it.getBlendingMode() == com.pico.spatial.core.ecs.resource.BlendingMode.TRANSPARENT }) return
            val center = part.getVisualBounds(part, recursive=false, enabledOnly=false).center
            if (!outlineOnly) {
                val world = part.convertPositionTo(center,null)
                val toEye = eye?.minus(world)
                val offset = if (toEye != null && toEye.length() > .01f)
                    part.convertPositionFrom(world+toEye.normalize()*.002f,null)-center else Vector3.ZERO
                val layer = Entity().apply {
                    setName("navigationGlow")
                    components.set(TransformComponent())
                    place(offset.x,offset.y,offset.z)
                    components.set(ModelComponent(mesh, Array(source.materials.size.coerceAtLeast(1)) { glow }))
                }
                part.addChild(layer)
                layers.add(layer)
            }
            val shell = Entity().apply {
                setName("navigationGlow")
                components.set(TransformComponent())
                val scale = 1.035f
                place(center.x*(1f-scale),center.y*(1f-scale),center.z*(1f-scale),scale)
                components.set(ModelComponent(mesh, Array(source.materials.size.coerceAtLeast(1)) { rim }))
            }
            part.addChild(shell)
            layers.add(shell)
        }
        visit(holder)
    }

    private var brightness = -1f

    fun brightness(value: Float) {
        if (brightness == value) return
        val visible = value > 0f
        val toggle = brightness < 0f || visible != (brightness > 0f)
        brightness = value
        layers.forEach {
            if (it.valid) {
                if (toggle) it.enabled = visible
                if (visible) it.setOpacity(value)
            }
        }
    }

    fun close() { show(null) }
}

// Dimensions of the exposed canvas and its local front face in each shop GLB.
private fun frameOpening(frame: Furnishing): Vector3 = when (frame.modelId) {
    "petite_maple_frame" -> Vector3(.1915f, .2563f, .022f)
    "gallery_oak_frame" -> Vector3(.3874f, .5026f, .022f)
    "salon_gilt_frame" -> Vector3(.6912f, .5400f, .022f)
    "ref02_02" -> Vector3(.48f, .86f, -.007f)
    else -> error("Missing opening for ${frame.modelId}")
}

private fun mountedPrint(context: Context, holder: Entity, frame: Furnishing, art: Furnishing): RoomSign {
    val opening = frameOpening(frame)
    val image = BitmapFactory.decodeResource(context.resources, art.thumbnail)
    val scale = minOf(opening.x / image.width, opening.y / image.height)
    return RoomSign(holder, "mountedPrint", image.width * scale, image.height * scale).also {
        it.entity.place(0f, 0f, opening.z)
        it.show(art.modelId) { image }
    }
}

/** Keep the same independent transforms and action targets when the baked daylight shell is replaced. */
internal suspend fun decorateRoom(context: Context, shell:Entity, root:Entity, content:SpatialViewContent, state:RoomFurnishing,
                                  record: RoomRecordPlayer, bounds: MutableMap<String,DecorBounds>,
                                  hovered: () -> String?, focused: () -> String?, externalModel: (String) -> Entity?, eye: () -> Vector3?, discoverable: (String) -> Boolean, choose:(String)->Boolean) {
    val models=mutableMapOf<String,Entity>();shell.allNamedGroups(models)
    val prints = mutableMapOf<String, Pair<String, RoomSign>>()
    // Only authored children form a copy. Interaction targets belong to their individual holders.
    val loftVisuals = models.mapValues { (_, holder) -> holder.getChildren().filterNot {
        it.getName().startsWith("decor:") || it.getName() == "navigationGlow"
    }.toList() }
    val loose=mutableListOf<Entity>()
    val targets=mutableListOf<Entity>()
    val last=mutableMapOf<String,DecorPose>()
    val glow = FurnitureGlow()
    val destinationGlows = roomStations.associateWith { FurnitureGlow(outlineOnly = true) }
    val shimmerStart = SystemClock.uptimeMillis()
    var muted: Entity? = null
    fun restoreHover() {
        muted?.takeIf { it.valid }?.components?.set(HoverEffectComponent())
        muted = null
    }
    fun prepare(holder: Entity, piece: Furnishing) {
        holder.setName("decor:${piece.id}")
        if (piece.id == "stand") {
            // Include the collectible and vitrine above the pedestal in the same station target.
            holder.makeTappable(Vector3(piece.width,piece.height,piece.depth),piece.height*.5f)
            registerFurnitureAction(content,holder,piece) { choose(piece.id) }
            return
        }
        val box = holder.getVisualBounds(holder, recursive=true, enabledOnly=false)
        val half = (box.max-box.min)*.5f
        bounds[piece.id] = DecorBounds(RoomSpot(box.center.x,box.center.y,box.center.z), RoomSpot(half.x,half.y,half.z))
        if (piece.id == "piggy-bank") {
            holder.makeTappable(Vector3(piece.width, piece.height, piece.depth), piece.height * .5f)
            registerFurnitureAction(content, holder, piece) { choose(piece.id) }
        } else mountMeshTargets(holder,piece,content,choose,targets)
    }
    val visibility=mutableMapOf<String,Boolean>()
    try {
        // Replace only the authored turntable payload, preserving its placement and controls.
        val turntable=Entity.loadSuspend("asset://props/reference-turntable.glb")
        if (!shell.valid || !root.valid) { turntable.releaseScene(); return }
        models["record-player"]?.let { holder ->
            holder.getChildren().toList().forEach { it.releaseScene() }
            holder.addChild(turntable)

        }
        val bank = Entity.loadSuspend("asset://furniture/piggy-bank.glb")
        if (!shell.valid || !root.valid) { bank.releaseScene(); return }
        root.addChild(bank)
        loose.add(bank)
        models["piggy-bank"] = bank
        for ((id,holder) in models) state.pieces[id]?.let { prepare(holder,it) }
        val deck=mutableListOf<Entity>()
        fun descendants(entity: Entity) { deck.add(entity); entity.getChildren().forEach(::descendants) }
        descendants(turntable)
        val discs=deck.filter { it.getName() in setOf("Amber vinyl","Ivory limewash") }
        // Animation and gaze continue independently of the much rarer layout changes.
        var lastIds: List<String>? = null
        var lastSaved: Map<String, DecorPose>? = null
        var lastArt: Map<String, String>? = null
        var lastCarried: String? = null
        var lastTurns = 0
        var previewing = false
        suspend fun refreshFurniture() {
            if (lastIds === state.placedIds && lastSaved === state.saved && lastArt === state.framedArtwork &&
                lastCarried == state.carrying && lastTurns == state.quarterTurns && previewing == (state.preview != null)) return
            lastIds = state.placedIds
            lastSaved = state.saved
            lastArt = state.framedArtwork
            lastCarried = state.carrying
            lastTurns = state.quarterTurns
            previewing = state.preview != null
            val active = state.placedIds.toSet()
            for(id in active) {
                if(id=="machine") continue
                val piece=state.pieces.getValue(id)
                val model=models[id] ?: if(piece.origin==null) {
                    val original = loftVisuals[piece.modelId]
                    val payload = if (original == null) Entity.loadSuspend("asset://${piece.asset}") else Entity().apply {
                        components.set(TransformComponent())
                        fun clearGlow(node: Entity) {
                            for (child in node.getChildren().toList()) {
                                if (child.getName() == "navigationGlow") child.releaseScene() else clearGlow(child)
                            }
                        }
                        for (part in original) {
                            part.clone(Entity.CloneOptions(true, true))?.let { child ->
                                clearGlow(child)
                                addChild(child)
                            }
                        }
                    }
                    if (!shell.valid || !root.valid) { payload.releaseScene();return }
                    Entity().apply {
                        components.set(TransformComponent())
                        addChild(payload);prepare(this,piece)
                        root.addChild(this);loose.add(this);models[id]=this
                    }
                } else continue
                val artId = state.framedArtwork[id]
                if (artId != null && prints[id]?.first != artId) {
                    prints.remove(id)?.second?.close()
                    prints[id] = artId to mountedPrint(context, model, piece, state.pieces.getValue(artId))
                }
                val p=state.visualPose(id)
                if(last[id]!=p) {
                    model.place(p.at.x,p.at.y,p.at.z,yaw=p.yaw-piece.baseYaw)
                    if (piece.wall && p.wallTurns != 0) {
                        model.components[TransformComponent::class.java]?.setQuaternion(
                            EulerAngles(0f,p.yaw,0f).toQuat() * EulerAngles(0f,0f,90f*p.wallTurns).toQuat() *
                                EulerAngles(0f,-piece.baseYaw,0f).toQuat())
                    }
                    last[id]=p
                }
                if (visibility[id] != true) { model.enabled = true; visibility[id] = true }
            }
            for (id in prints.keys - active) prints.remove(id)?.second?.close()
            for ((id,model) in models) if(id !in active && visibility[id]!=false) {model.enabled=false;visibility[id]=false}
        }
        var spin = 180f
        var lastTick = SystemClock.uptimeMillis()
        var nextRefresh = lastTick
        while (root.valid && shell.valid) {
            val now = SystemClock.uptimeMillis()
            if (record.isPlaying) {
                spin = (spin - (now - lastTick) * .2f) % 360f // 33⅓ RPM
                discs.forEach { it.components[TransformComponent::class.java]?.setEulerAngles(EulerAngles(0f,spin,0f)) }
            }
            lastTick = now
            if (now < nextRefresh) {
                withFrameNanos { }
                continue
            }
            nextRefresh = now + 32L
            refreshFurniture()
            val focus = focused()
            val selected = focus?.let { models[it] ?: externalModel(it) }
            if (selected !== muted) {
                restoreHover()
                if (selected?.valid == true && selected.components[HoverEffectComponent::class.java] != null) {
                    selected.components.remove(HoverEffectComponent::class.java)
                    muted = selected
                }
            }
            val over = hovered()?.takeUnless { it == focus }?.let { models[it] ?: externalModel(it) }
            glow.show(over?.takeIf { it.valid && it.enabled }, eye())
            if (over != null) glow.brightness(.28f)
            val phase = ((now - shimmerStart) % 10_000L) / 1000f
            val brightness = if (phase < 2f)
                (kotlin.math.sin(phase * Math.PI / 2).toFloat() * .72f) else 0f
            for ((id, hint) in destinationGlows) {
                val model = (models[id] ?: externalModel(id))?.takeIf { it.valid && it.enabled }
                // Only outline the silhouette; never duplicate the solid surface glow.
                if (brightness > 0f && discoverable(id) && model !== over) {
                    hint.show(model)
                    hint.brightness(brightness)
                } else hint.brightness(0f)
            }
            if (record.isPlaying) withFrameNanos { } else delay(32)
        }
    } finally {
        // Action proxies belong to this decoration pass, including proxies on imported groups.
        // Destroying the shell alone does not unregister these independently published targets.
        restoreHover()
        glow.close()
        destinationGlows.values.forEach { it.close() }
        prints.values.forEach { it.second.close() }
        bounds.clear()
        targets.forEach { it.releaseScene() }
        loose.forEach { it.releaseScene() }
    }
}
