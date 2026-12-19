package com.jenn.blindboxworld.content

import android.content.Context
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.atan2

internal const val WORLD_PICKUP_RADIUS = .56f
internal const val WORLD_PICKUPS = 30
internal const val WORLD_SCALE = 2.4f
internal const val ACTOR_HEIGHT = .88f
internal const val FOLLOW_DISTANCE = 3.2f

/** A surface on the website's bidirectional, clearance-checked movement graph. */
internal data class WorldCell(
    val ix: Int, val iz: Int, val ground: Float, val water: Float, val links: IntArray,
)

internal class WorldTerrain(
    val cell: Float,
    val cells: List<WorldCell>,
    val pickupCells: List<Int>,
    val runSpeed: Float,
    val spawnIndex: Int = 0,
    val decalGround: DecalGround? = null,
    private val footGround: DecalGround? = null,
    val capture: WorldTerrain? = null,
    private val captureIndices: IntArray? = null,
    val pondLevel: Float? = null,
    spawnPoint: Vector3? = null,
) {
    private fun center(i: Int) = (i + .5f) * cell
    val spawn = spawnPoint ?: cells[spawnIndex].let { Vector3(center(it.ix), it.ground, center(it.iz)) }
    // Keep the original Tung entry framing. The other captures use their own authored spawns.
    val origin: Vector3 = capture?.origin ?: Vector3(-spawn.x * WORLD_SCALE, (.12f - spawn.y) * WORLD_SCALE, -(spawn.z + 1.08f) * WORLD_SCALE)
    private fun stage(x: Float, y: Float, z: Float) =
        Vector3(origin.x + x * WORLD_SCALE, origin.y + y * WORLD_SCALE, origin.z + z * WORLD_SCALE)
    val actorStart = stage(spawn.x, spawn.y, spawn.z)
    fun entryFacing(figure: FigureInfo): Float {
        if (figure.id != "niu-lai") return figure.spawnFacing
        // Aim down the lake beside the grassy bank so the grazer clears the welcome card.
        return Math.toDegrees(atan2(-11.2f - spawn.x, -.72f - spawn.z).toDouble()).toFloat()
    }
    val pickupPositions = pickupCells.map { i ->
        val p = cells[i]
        val height = if (p.water.isFinite()) p.water + .11f else p.ground + .22f
        stage(center(p.ix), height, center(p.iz))
    }

    private fun columnKey(x: Int, z: Int) = (x.toLong() shl 32) or (z.toLong() and 0xffffffffL)
    private val columns = cells.indices.groupBy { columnKey(cells[it].ix, cells[it].iz) }

    fun hitCell(point: Vector3): Int? {
        val ix = floor(point.x / cell).toInt()
        val iz = floor(point.z / cell).toInt()
        val tolerance = cell * .0002f
        var best: Int? = null
        var gap = Float.POSITIVE_INFINITY
        for (z in iz-1..iz+1) for (x in ix-1..ix+1) {
            if (point.x < x*cell-tolerance || point.x > (x+1)*cell+tolerance ||
                point.z < z*cell-tolerance || point.z > (z+1)*cell+tolerance) continue
            for (i in columns[columnKey(x,z)].orEmpty()) {
                val vertical = abs(surfaceHeight(i,point.x,point.z)-point.y)
                if (vertical < gap || (vertical == gap && x == ix && z == iz)) {
                    best = i
                    gap = vertical
                }
            }
        }
        return best
    }

    /** Project only the blocked component of a tap; preserve travel along the edge. */
    fun legalPoint(i: Int, x: Float, z: Float): GroundPoint {
        val p = cells[i]
        val cx = center(p.ix)
        val cz = center(p.iz)
        val half = cell * .5f
        val epsilon = cell * .0001f
        val margin = cell * .43f + epsilon
        fun extent(link: Int) = half - if (link < 0) margin else epsilon
        var dx = (x-cx).coerceIn(-extent(p.links[1]),extent(p.links[0]))
        var dz = (z-cz).coerceIn(-extent(p.links[3]),extent(p.links[2]))
        if (!fitsFootprint(i,cx+dx,cz+dz)) {
            val ex = half-abs(dx)
            val ez = half-abs(dz)
            val scale = margin / hypot(ex,ez).coerceAtLeast(epsilon)
            dx = kotlin.math.sign(dx) * (half-ex*scale)
            dz = kotlin.math.sign(dz) * (half-ez*scale)
        }
        return GroundPoint(i,cx+dx,cz+dz)
    }

    fun interiorTerrain(walk: List<WorldCell>, picks: List<Int>, start: Int, indices: IntArray,
                        spawnPoint: Vector3? = null) =
        WorldTerrain(cell, walk, picks, runSpeed, start, decalGround, footGround, this, indices, pondLevel, spawnPoint)

    /**
     * Sweep a stereo head box from the walker through the original connected capture.
     * Testing only the end cell would allow a camera to jump across a gap or onto
     * another storey. Four corner rays cover both eyes at any tracked head yaw.
     */
    fun cameraFraction(index: Int, x: Float, z: Float, dx: Float, dz: Float): Float {
        val map = capture ?: this
        val start = captureIndices?.get(index) ?: index
        val half = .043f / WORLD_SCALE
        var limit = 1f
        for (corner in 0..3) {
            val ox = x + if (corner and 1 == 0) half else -half
            val oz = z + if (corner and 2 == 0) half else -half
            val side = map.nextCell(start, ox, z)
            if (side < 0) return 0f
            var i = map.nextCell(side, ox, oz)
            if (i < 0) return 0f
            val stepX = if (dx > 0f) 0 else 1
            val stepZ = if (dz > 0f) 2 else 3
            val strideX = cell / abs(dx)
            val strideZ = cell / abs(dz)
            val node = map.cells[i]
            var tx = if (dx == 0f) Float.POSITIVE_INFINITY else
                ((node.ix + if (dx > 0f) 1 else 0)*cell - ox) / dx
            var tz = if (dz == 0f) Float.POSITIVE_INFINITY else
                ((node.iz + if (dz > 0f) 1 else 0)*cell - oz) / dz
            while (minOf(tx, tz) <= limit) {
                val crossing = minOf(tx, tz)
                i = if (tx <= tz) {
                    tx += strideX
                    map.cells[i].links[stepX]
                } else {
                    tz += strideZ
                    map.cells[i].links[stepZ]
                }
                if (i < 0) {
                    limit = (crossing - .0002f).coerceAtLeast(0f)
                    break
                }
            }
        }
        return limit
    }

    /** A frame advances less than one cell per axis. A missing edge is a wall, cliff, or map boundary. */
    fun nextCell(current: Int, x: Float, z: Float): Int {
        val node = cells[current]
        val dx = floor(x / cell).toInt() - node.ix
        val dz = floor(z / cell).toInt() - node.iz
        return when {
            dx == 0 && dz == 0 -> current
            dx == 1 && dz == 0 -> node.links[0]
            dx == -1 && dz == 0 -> node.links[1]
            dx == 0 && dz == 1 -> node.links[2]
            dx == 0 && dz == -1 -> node.links[3]
            else -> -1
        }
    }

    /** Exported links certify travel between cell centres. A body near an
     * unlinked cell edge or an obstructed inside corner still needs clearance. */
    fun fitsFootprint(index: Int, x: Float, z: Float): Boolean {
        val p = cells[index]
        val dx = x - center(p.ix)
        val dz = z - center(p.iz)
        val xLink = p.links[if (dx >= 0f) 0 else 1]
        val zLink = p.links[if (dz >= 0f) 2 else 3]
        // Cell centres already include the website's body-radius erosion.
        // Spend only the remaining half-cell clearance on off-centre motion.
        val margin = cell * .43f
        val edgeX = cell * .5f - abs(dx)
        val edgeZ = cell * .5f - abs(dz)
        if ((xLink < 0 && edgeX < margin) || (zLink < 0 && edgeZ < margin)) return false
        if (edgeX * edgeX + edgeZ * edgeZ >= margin * margin) return true
        if (xLink < 0 || zLink < 0) return false
        val diagonal = cells[xLink].links[if (dz >= 0f) 2 else 3]
        return diagonal >= 0 && diagonal == cells[zLink].links[if (dx >= 0f) 0 else 1]
    }

    /** Interpolate only between connected surfaces on the same deck. This
     * forms an actual ramp from the swimming depth to the top of a bank. */
    fun bedAt(index: Int, x: Float, z: Float): Float {
        if (capture != null) return capture.bedAt(captureIndices!![index], x, z)
        val p = cells[index]
        if (pondLevel != null && footGround != null) return footGround.sample(x, z, p.ground)
        val dx = (x - center(p.ix)) / cell
        val dz = (z - center(p.iz)) / cell
        val xi = if (dx >= 0f) 0 else 1
        val zi = if (dz >= 0f) 2 else 3
        val xn = cells.getOrNull(p.links[xi])
        val zn = cells.getOrNull(p.links[zi])
        val corner = xn?.links?.get(zi)
        val yn = if (corner != null && corner >= 0 && zn?.links?.get(xi) == corner) cells[corner].ground else p.ground
        val sx = abs(dx)
        val sz = abs(dz)
        val a = p.ground * (1f-sx) + (xn?.ground ?: p.ground) * sx
        val b = (zn?.ground ?: p.ground) * (1f-sx) + yn * sx
        val deck = a * (1f-sz) + b * sz
        val surveyed = footGround?.sample(x, z, deck) ?: return deck
        return if (p.water.isFinite()) maxOf(p.ground, surveyed) else surveyed
    }

    companion object {
        fun footingAsset(slug: String): String? = when (slug) {
            "niu-lai" -> "worlds/$slug/valley/footing.bin"
            "strawberlina" -> "worlds/$slug/decal-ground.bin"
            "secret-capybara-toilet" -> "worlds/$slug/garden-pond/footing.bin"
            else -> null
        }

        fun gardenWaterLevel(slug: String, cells: List<WorldCell>): Float? =
            if (slug == "secret-capybara-toilet") cells.first { it.water.isFinite() }.water else null

        fun navigationAsset(slug: String): String = when (slug) {
            "niu-lai" -> "worlds/$slug/valley/navigation.json"
            "chill-guy" -> "worlds/$slug/meadow/navigation.json"
            "ballerina-capuccina" -> "worlds/$slug/foyer/navigation.json"
            "secret-capybara-toilet" -> "worlds/$slug/garden-pond/navigation.json"
            else -> "worlds/$slug/navigation.json"
        }

        suspend fun load(context: Context, slug: String): WorldTerrain = withContext(Dispatchers.IO) {
            val json = context.assets.open(navigationAsset(slug)).bufferedReader().use { JSONObject(it.readText()) }
            val cells = json.getJSONArray("nodes").let { rows ->
                List(rows.length()) { i ->
                    val row = rows.getJSONArray(i)
                    WorldCell(row.getInt(0), row.getInt(1), row.getDouble(2).toFloat(),
                        if (row.isNull(3)) Float.NaN else row.getDouble(3).toFloat(),
                        IntArray(4) { row.getInt(4 + it) })
                }
            }
            val picks = json.getJSONArray("pickups")
            require(picks.length() == WORLD_PICKUPS) { "$slug must contain $WORLD_PICKUPS pickups" }
            val pickupCells = List(WORLD_PICKUPS) { picks.getInt(it) }
            require(pickupCells.distinct().size == WORLD_PICKUPS) { "$slug has overlapping pickup cells" }
            require(pickupCells.all { it in cells.indices }) { "$slug has an invalid pickup cell" }
            val spawnIndex = json.optInt("spawnIndex", 0)
            require(spawnIndex in cells.indices)
            val reachable = mutableSetOf(spawnIndex)
            val pending = ArrayDeque<Int>(); pending.add(spawnIndex)
            while (pending.isNotEmpty()) {
                for (next in cells[pending.removeFirst()].links) {
                    require(next == -1 || next in cells.indices) { "$slug has an invalid navigation link" }
                    if (next >= 0 && reachable.add(next)) pending.add(next)
                }
            }
            require(pickupCells.all { it in reachable }) { "$slug has a pickup disconnected from the spawn" }
            val folder = "worlds/$slug"
            val decal = if ("decal-ground.bin" in context.assets.list(folder).orEmpty())
                context.assets.open("$folder/decal-ground.bin").buffered().use { DecalGround(java.io.DataInputStream(it)) }
                else null
            val footing = footingAsset(slug)?.let { path ->
                if (path == "$folder/decal-ground.bin") decal else context.assets.open(path).buffered().use { DecalGround(java.io.DataInputStream(it)) }
            }
            WorldTerrain(json.getDouble("cell").toFloat(), cells, pickupCells,
                json.getDouble("runSpeed").toFloat(), spawnIndex, decal, footing, pondLevel = gardenWaterLevel(slug, cells)).playableInterior(slug)
        }
    }
}


/** Shared by the controller and route replay. Collision checks every crossed part of a frame. */
internal class WorldWalker(private val terrain: WorldTerrain, private val neckDepth: Float?,
                           val cattle: CowContacts? = null) {
    var x = terrain.spawn.x
        private set
    var z = terrain.spawn.z
        private set
    var cellIndex = terrain.spawnIndex
        private set
    private val acquired = BooleanArray(terrain.pickupCells.size)
    private val surface get() = terrain.cells[cellIndex]
    val ground get() = terrain.bedAt(cellIndex, x, z)
    val waterLevel get() = terrain.pondLevel ?: surface.water
    val waterDepth get() = waterLevel - ground
    val swimming get() = if (terrain.pondLevel != null && neckDepth != null) waterDepth >= neckDepth else waterDepth > .06f
    val support get() = if (swimming && neckDepth != null) maxOf(ground, waterLevel - neckDepth) else ground

    var touchedCow = false
        private set

    init { cattle?.track(x,support,z) }

    fun pace(strength: Float): Float {
        // Preserve a slow precision range; use full deflection to run a large world course.
        val sprint = ((strength - .48f) / .52f).coerceIn(0f, 1f)
        return strength * (.90f + (terrain.runSpeed - .90f) * sprint * sprint) *
            if (swimming) .72f else 1f
    }

    fun advance(dx: Float, dz: Float, strength: Float, seconds: Float, lift: Float, caught: (Int) -> Unit) {
        touchedCow = false
        val duration = seconds.coerceIn(0f, .25f)
        val pieces = ceil(terrain.runSpeed * duration / (WORLD_SCALE * terrain.cell * .3f)).toInt().coerceAtLeast(1)
        fun clearOfCow(nx: Float, nz: Float): Boolean {
            if (cattle == null || (nx == x && nz == z)) return true
            if (!cattle.hit(nx, support+lift/WORLD_SCALE, nz, dx, dz)) return true
            touchedCow = true
            return false
        }
        repeat(pieces) {
            val step = pace(strength) * duration / pieces / WORLD_SCALE
            val nextX = x + dx * step
            val cx = terrain.nextCell(cellIndex, nextX, z)
            if (cx >= 0 && terrain.fitsFootprint(cx, nextX, z) && clearOfCow(nextX,z)) { x = nextX; cellIndex = cx }
            val nextZ = z + dz * step
            val cz = terrain.nextCell(cellIndex, x, nextZ)
            if (cz >= 0 && terrain.fitsFootprint(cz, x, nextZ) && clearOfCow(x,nextZ)) { z = nextZ; cellIndex = cz }
            cattle?.track(x,support+lift/WORLD_SCALE,z)
            collect(lift, caught)
        }
    }

    fun collect(lift: Float, caught: (Int) -> Unit) {
        val px = terrain.origin.x + x * WORLD_SCALE
        val pz = terrain.origin.z + z * WORLD_SCALE
        val feet = terrain.origin.y + support * WORLD_SCALE + lift
        for (i in terrain.pickupPositions.indices) {
            if (acquired[i]) continue
            val item = terrain.pickupPositions[i]
            val dx = item.x - px
            val dz = item.z - pz
            if (dx*dx + dz*dz <= WORLD_PICKUP_RADIUS * WORLD_PICKUP_RADIUS && item.y >= feet - .13f && item.y <= feet + ACTOR_HEIGHT + .18f) {
                acquired[i] = true
                caught(i)
            }
        }
    }
}
