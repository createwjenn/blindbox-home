package com.jenn.blindboxworld.content

import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.*

internal data class GroundPress(val eye: Vector3, val hit: Vector3, val margin: Boolean? = null)

// Use the rendered pickup bounds before adding its gold hint. Each bobbing collectible
// supplies a destination at its own feet, even when the ray would hit distant scenery.
internal fun Entity.mountPickupHit() {
    val bounds = getVisualBounds(this, recursive = true, enabledOnly = false)
    if (bounds.isEmpty()) return
    components.set(InteractableComponent())
    components.set(CollisionComponent(collisionShape=listOf(
        ShapeResource.createBox(bounds.size).offsetByTranslation(bounds.center)
    ), physicsMaterial=PhysicsMaterialResource()))
}

// The scanned scenery has no raycast geometry. Match the pointer surface to the
// same navigable decks and water levels used by the walker, including overpasses.
internal fun WorldTerrain.mountPickSurface(world: Entity) {
    cells.chunked(1024).forEachIndexed { chunk, group ->
        val vertices = ArrayList<Vector3>(9 * group.size)
        val triangles = ArrayList<Int>(24 * group.size)
        for ((offset, p) in group.withIndex()) {
            val index = chunk * 1024 + offset
            val base = vertices.size
            // Sample the same sloping surface as the feet. A flat tile gives
            // a different ray intersection, especially at shallow viewing angles.
            val steps = if (decalGround != null) 6 else 2
            val stride = steps + 1
            for (z in 0..steps) for (x in 0..steps) {
                val px = (p.ix + x.toFloat()/steps) * cell
                val pz = (p.iz + z.toFloat()/steps) * cell
                val nav = surfaceHeight(index, px, pz)
                vertices.add(Vector3(px, decalGround?.sample(px,pz,nav) ?: nav, pz))
            }
            for (z in 0 until steps) for (x in 0 until steps) {
                val i = base + z * stride + x
                triangles.addAll(listOf(i,i+stride,i+stride+1,i,i+stride+1,i+1))
            }
        }
        val mesh = MeshResource.createWithMeshModel(MeshModel(vertices, triangles), null, "walk-surface-$chunk")
        world.addChild(Entity().apply {
            setName("walkSurface")
            components.set(TransformComponent())
            components.set(InteractableComponent())
            components.set(CollisionComponent(collisionShape=listOf(ShapeResource.createStaticMesh(mesh)), physicsMaterial=PhysicsMaterialResource()))
        })
    }
    // Behind all playable decks. Forward taps just beyond the scanned floor still
    // report a pointer ray, while nearer ground and collectible colliders win.
    val minX = cells.minOf { it.ix } * cell
    val maxX = (cells.maxOf { it.ix } + 1) * cell
    val minZ = cells.minOf { it.iz } * cell
    val maxZ = (cells.maxOf { it.iz } + 1) * cell
    val bottom = cells.minOf { it.ground } - .15f
    val width = maxX - minX + 2f
    val depth = maxZ - minZ + 2f
    val height = cells.maxOf { if (it.water.isFinite()) maxOf(it.water,it.ground) else it.ground } - bottom + .18f
    val hx = width * .5f
    val hz = depth * .5f
    // Inward-facing rim catches shallow rays aimed at the distant landscape.
    // From outside the map the near wall is back-facing and leaves the ground selectable.
    val corners = listOf(Vector3(-hx,0f,-hz), Vector3(hx,0f,-hz),
        Vector3(hx,0f,hz), Vector3(-hx,0f,hz))
    val vertices = corners + corners.map { it + Vector3(0f,height,0f) }
    val indices = mutableListOf(0,2,1,0,3,2)
    for (a in corners.indices) {
        val b = (a+1) % 4
        indices.addAll(listOf(a,b,b+4,a,b+4,a+4))
    }
    val mesh = MeshResource.createWithMeshModel(MeshModel(vertices,indices),null,"world-pick-margin")
    world.addChild(Entity().apply {
        setName("walkSurfaceMargin")
        components.set(TransformComponent())
        place((minX+maxX)*.5f, bottom, (minZ+maxZ)*.5f)
        components.set(InteractableComponent())
        components.set(CollisionComponent(collisionShape=listOf(ShapeResource.createStaticMesh(mesh)),
            physicsMaterial=PhysicsMaterialResource()))
    })

}

internal fun WorldTerrain.surfaceHeight(i: Int, x: Float, z: Float): Float {
    val bed = bedAt(i, x, z)
    val water = pondLevel ?: cells[i].water
    return if (water.isFinite()) max(bed, water) else bed
}

internal class WorldDestination(private val terrain: WorldTerrain, private val world: Entity,
                                private val onDestinationSelected: () -> Unit, orchard: Boolean = false) {
    private val route = TapRoute(terrain)
    var walker: WorldWalker? = null
    private val marker = TerrainDecal(terrain, world, TerrainDecal.Style.DESTINATION)
    private val cursor = TerrainDecal(terrain, world, TerrainDecal.Style.GAZE)

    private val contact = if (orchard) TerrainDecal(terrain, world, TerrainDecal.Style.SHADOW) else null

    fun showContact(walker: WorldWalker) {
        contact?.show(walker.cellIndex, walker.x, walker.z, .155f)
    }

    fun hideCursor() { if (cursor.entity.valid) cursor.entity.enabled = false }

    fun showCursor(press: GroundPress, physicalRadius: Float): Boolean {
        val goal = if (press.margin == true) target(press, true) else
            terrain.hitCell(press.hit)?.let { GroundPoint(it, press.hit.x, press.hit.z) }
        if (goal == null) { hideCursor(); return false }
        cursor.show(goal, physicalRadius / WORLD_SCALE)
        return true
    }
    private var shownLeg: RouteLeg? = null
    private var trail: Entity? = null

    fun target(press: GroundPress, margin: Boolean): GroundPoint? {
        val actor = walker ?: return null
        return if (margin) route.beyondFloorTarget(press, actor) else route.floorTarget(press.hit)
    }

    fun select(press: GroundPress, margin: Boolean) {
        val goal = target(press, margin) ?: return
        selectGoal(goal)
    }

    fun selectPickup(index: Int) {
        selectGoal(route.center(terrain.pickupCells[index]))
    }

    private fun selectGoal(goal: GroundPoint) {
        val actor = walker ?: return
        if (route.redirect(goal, actor)) {
            onDestinationSelected()
            showTrail(null)
        }
    }

    private fun showTrail(leg: RouteLeg?) {
        if (shownLeg === leg) return
        trail?.releaseScene()
        trail = null
        shownLeg = leg
        marker.entity.enabled = leg != null
        if (leg == null) return
        marker.show(leg.points.last(), .082f)
        val footprints = ShoeprintTrail(terrain)
        footprints.trace(leg, 1)
        trail = footprints.mesh()?.let { mesh ->
            Entity().apply {
                components.set(TransformComponent())
                val ink = glowMaterial(Color4.WHITE).apply { setCullingMode(MaterialCullingMode.NONE) }
                components.set(ModelComponent(mesh, ink))
                world.addChild(this)
            }
        }
    }

    fun cancel() {
        route.clear()
        showTrail(null)
    }

    fun advance(walker: WorldWalker, dt: Float, lift: Float, collect: (Int) -> Unit) {
        route.advance(walker, dt, lift, collect)
        showTrail(route.leg)
    }
}

internal data class GroundPoint(val cell: Int, val x: Float, val z: Float)
internal class RouteLeg(val start: GroundPoint, val points: List<GroundPoint>)

internal const val TAP_TRAVEL_STRENGTH = .85f

internal class TapRoute(private val terrain: WorldTerrain) {
    var leg: RouteLeg? = null
        private set
    private var nextIndex = 0
    private var followingCenters = false
    val active get() = leg != null

    fun center(i: Int): GroundPoint {
        val c = terrain.cells[i]
        return GroundPoint(i, (c.ix + .5f) * terrain.cell, (c.iz + .5f) * terrain.cell)
    }

    fun select(point: Vector3, walker: WorldWalker) = floorTarget(point)?.takeIf { redirect(it, walker) }

    fun floorTarget(point: Vector3): GroundPoint? {
        if (!point.x.isFinite() || !point.y.isFinite() || !point.z.isFinite()) return null
        val i = terrain.hitCell(point) ?: return null
        return terrain.legalPoint(i, point.x, point.z)
    }

    fun selectBeyondFloor(press: GroundPress, walker: WorldWalker) =
        beyondFloorTarget(press, walker)?.takeIf { redirect(it, walker) }

    fun beyondFloorTarget(press: GroundPress, walker: WorldWalker): GroundPoint? {
        val start = routeStart(walker)
        val height = terrain.surfaceHeight(start.cell, start.x, start.z)
        val ray = press.hit - press.eye
        // Use the ray at ground level, or the low perimeter face for a near-horizontal
        // ray. Never extrapolate beyond the actual hit or back through the viewer.
        val t = if (ray.y < -.00001f) ((height - press.eye.y) / ray.y).coerceIn(0f,1f) else 1f
        val aim = press.eye + ray * t
        val dx = aim.x - start.x
        val dz = aim.z - start.z
        val length = hypot(dx,dz)
        if (length < .0001f) return null
        var best: GroundPoint? = null
        var bestDistance = Float.POSITIVE_INFINITY
        for ((i, c) in terrain.cells.withIndex()) {
            // Lower bound first; most cells are never projected.
            val ex = (abs((c.ix + .5f) * terrain.cell - aim.x) - .5f * terrain.cell).coerceAtLeast(0f)
            val ez = (abs((c.iz + .5f) * terrain.cell - aim.z) - .5f * terrain.cell).coerceAtLeast(0f)
            if (ex*ex + ez*ez >= bestDistance) continue
            val goal = terrain.legalPoint(i, aim.x, aim.z)
            val along = ((goal.x-start.x)*dx + (goal.z-start.z)*dz) / length
            if (along < .0001f) continue
            val dy = terrain.surfaceHeight(i,goal.x,goal.z) - height
            val score = (goal.x-aim.x)*(goal.x-aim.x) + (goal.z-aim.z)*(goal.z-aim.z) + dy*dy
            if (score < bestDistance) { bestDistance = score; best = goal }
        }
        return best
    }

    private fun routeStart(walker: WorldWalker) = GroundPoint(walker.cellIndex, walker.x, walker.z)

    fun redirect(goal: GroundPoint, walker: WorldWalker): Boolean {
        val start = routeStart(walker)
        val points = plan(start, goal, smooth = true)
        if (points.isEmpty()) return false
        followingCenters = false
        leg = RouteLeg(start, points)
        nextIndex = 0
        return true
    }

    fun clear() {
        leg = null
        nextIndex = 0
    }

    // Check the same axis order, deck links and footprint as WorldWalker.
    private fun clearSegment(a: GroundPoint, b: GroundPoint, cattle: CowContacts? = null): Boolean {
        val dx = b.x - a.x
        val dz = b.z - a.z
        val pieces = ceil(hypot(dx, dz) / (terrain.cell * .1f)).toInt().coerceAtLeast(1)
        var previousZ = a.z
        var i = a.cell
        for (step in 1..pieces) {
            val f = step.toFloat() / pieces
            val x = a.x + dx * f
            val z = a.z + dz * f
            i = terrain.nextCell(i, x, previousZ)
            if (i < 0 || !terrain.fitsFootprint(i, x, previousZ) || cowAt(cattle, i, x, previousZ)) return false
            i = terrain.nextCell(i, x, z)
            if (i < 0 || !terrain.fitsFootprint(i, x, z) || cowAt(cattle, i, x, z)) return false
            previousZ = z
        }
        return i == b.cell
    }

    private fun cowAt(cattle: CowContacts?, cell: Int, x: Float, z: Float): Boolean {
        if (cattle == null) return false
        val height = terrain.surfaceHeight(cell, x, z)
        return cattle.bodies.any { it.overlaps(x, height, z) }
    }

    private fun plan(start: GroundPoint, goal: GroundPoint, smooth: Boolean,
                     cattle: CowContacts? = null): List<GroundPoint> {
        if (cowAt(cattle, goal.cell, goal.x, goal.z)) return emptyList()
        val path = mutableListOf<GroundPoint>()
        if (smooth && clearSegment(start, goal, cattle)) {
            return listOf(goal)
        }
        val previous = IntArray(terrain.cells.size) { -1 }
        val queue = ArrayDeque<Int>()
        queue.add(start.cell)
        previous[start.cell] = start.cell
        while (queue.isNotEmpty() && previous[goal.cell] < 0) {
            val i = queue.removeFirst()
            for (n in terrain.cells[i].links) if (n >= 0 && previous[n] < 0) {
                if (cattle != null) {
                    val from = if (i == start.cell) start else center(i)
                    val to = if (n == goal.cell) goal else center(n)
                    if (!clearSegment(from, to, cattle)) continue
                }
                previous[n] = i
                queue.add(n)
            }
        }
        if (previous[goal.cell] < 0) return emptyList()
        val waypoints = ArrayDeque<GroundPoint>()
        waypoints.add(goal)
        var cursor = goal.cell
        while (cursor != start.cell) {
            if (cattle == null || cursor != goal.cell) waypoints.addFirst(center(cursor))
            cursor = previous[cursor]
        }
        if (cattle == null) waypoints.addFirst(center(start.cell))
        if (!smooth) return waypoints.toList()
        var anchor = start
        var last = start
        for (point in waypoints) {
            if (!clearSegment(anchor, point, cattle)) {
                path.add(last)
                anchor = last
            }
            last = point
        }
        path.add(goal)
        return path
    }

    fun advance(walker: WorldWalker, dt: Float, lift: Float, collect: (Int) -> Unit): Boolean {
        var remaining = dt.coerceIn(0f, .25f)
        while (remaining > 0f && active) {
            val leg = leg ?: break
            val next = leg.points[nextIndex]
            val dx = next.x - walker.x
            val dz = next.z - walker.z
            val length = hypot(dx, dz)
            if (length < .00001f) {
                nextIndex++
                if (nextIndex == leg.points.size) {
                    clear()
                }
                continue
            }
            val speed = walker.pace(TAP_TRAVEL_STRENGTH) / WORLD_SCALE
            val step = minOf(remaining, length / speed, terrain.cell * .1f / speed)
            val oldX = walker.x
            val oldZ = walker.z
            walker.advance(dx / length, dz / length, TAP_TRAVEL_STRENGTH, step, lift, collect)
            remaining -= step
            if (walker.touchedCow) {
                val start = routeStart(walker)
                val points = plan(start, leg.points.last(), smooth = true, cattle = walker.cattle)
                if (points.isEmpty()) clear()
                else {
                    this.leg = RouteLeg(start, points)
                    nextIndex = 0
                    followingCenters = false
                }
                break
            }
            if (walker.x == oldX && walker.z == oldZ) {
                // A sub-ULP tail after a waypoint cannot move a Float coordinate.
                // Keep the route and spend the next frame's full movement budget.
                if (step * speed < .00001f) break
                if (followingCenters) { clear(); break }
                // A diagonal shortcut can graze a corner differently at a different frame rate.
                // Rejoin the linked tile centers from the actual position before retrying the goal.
                val start = routeStart(walker)
                val points = plan(start, leg.points.last(), smooth = false)
                if (points.isEmpty()) { clear(); break }
                this.leg = RouteLeg(start, points)
                nextIndex = 0
                followingCenters = true
            }
        }
        return active
    }
}
