package com.jenn.blindboxworld.content

import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlin.math.hypot

/** Nearby missing navigation edges become a short, glowing fence. It never moves the camera. */
internal class WorldBoundary(private val terrain: WorldTerrain, parent: Entity, orchard: Boolean = false) {
    // The orchard has a visible grass verge. Show one low dash only at its inner limit.
    private val heights = if (orchard) floatArrayOf(.085f) else floatArrayOf(.12f, .38f)
    private val reach = if (orchard) .52f else 1.25f
    private val fade = if (orchard) .39f else .65f
    private val opacity = if (orchard) .64f else 1f
    private val width = terrain.cell * WORLD_SCALE * if (orchard) .62f else 1f
    private val root = Entity().apply { components.set(TransformComponent()); parent.addChild(this) }
    private val mesh = MeshResource.createBox(Vector3(width, .025f, .025f), if (orchard) .011f else 0f)
    private val material = glowMaterial(if (orchard) Color4(.98f, .78f, .45f, 1f) else Color4(.42f, .95f, .90f, 1f))
    private val rails = List(if (orchard) 24 else 96) {
        Entity().apply {
            components.set(TransformComponent()); components.set(ModelComponent(mesh, material))
            root.addChild(this); enabled = false
        }
    }
    private val railEdges = arrayOfNulls<Vector3>(rails.size)
    private val railAlphas = FloatArray(rails.size) { -1f }
    private var visibleRails = 0
    private var lastX = Float.NaN
    private var lastZ = Float.NaN
    private var lastCell = -1
    private var edges = emptyList<Pair<Vector3, Float>>()
    fun update(cell: Int, x: Float, z: Float) {
        if (cell == lastCell && x == lastX && z == lastZ) return
        lastX = x
        lastZ = z
        if (cell != lastCell) {
            lastCell = cell
            val nearby = mutableSetOf(cell)
            var frontier = setOf(cell)
            repeat(5) {
                frontier = frontier.flatMap { terrain.cells[it].links.toList() }
                    .filter { it >= 0 && nearby.add(it) }.toSet()
            }
            edges = nearby.flatMap { index ->
                val p = terrain.cells[index]
                p.links.indices.filter { p.links[it] < 0 }.map { direction ->
                    val ex = (p.ix + .5f) * terrain.cell + when (direction) { 0 -> .5f; 1 -> -.5f; else -> 0f } * terrain.cell
                    val ez = (p.iz + .5f) * terrain.cell + when (direction) { 2 -> .5f; 3 -> -.5f; else -> 0f } * terrain.cell
                    Pair(Vector3(ex, if (p.water.isFinite()) maxOf(p.ground, p.water) else p.ground, ez),
                        if (direction < 2) 90f else 0f)
                }
            }
        }
        var n = 0
        // Sorting only matters when there are more edges than available markers.
        val visible = if (edges.size <= rails.size / heights.size) edges
            else edges.sortedBy { hypot(it.first.x-x, it.first.z-z) }
        for ((p, yaw) in visible) {
            val range = hypot(p.x-x, p.z-z) * WORLD_SCALE
            if (range >= reach || n + heights.size > rails.size) continue
            val alpha = ((reach-range)/fade).coerceIn(0f, 1f) * opacity
            for (height in heights) {
                rails[n].apply {
                    if (n >= visibleRails) enabled = true
                    // The edge coordinates stay fixed until the walker changes cells.
                    if (railEdges[n] !== p) {
                        place(terrain.origin.x+p.x*WORLD_SCALE, terrain.origin.y+p.y*WORLD_SCALE+height,
                            terrain.origin.z+p.z*WORLD_SCALE, yaw=yaw)
                        railEdges[n] = p
                    }
                    if (railAlphas[n] != alpha) {
                        setOpacity(alpha)
                        railAlphas[n] = alpha
                    }
                    n++
                }
            }
        }
        for (i in n until visibleRails) rails[i].enabled = false
        visibleRails = n
    }
    fun close() { root.releaseScene(); mesh.close(); material.close() }
}
