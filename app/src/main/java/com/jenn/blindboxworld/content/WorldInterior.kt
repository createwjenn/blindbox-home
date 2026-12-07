package com.jenn.blindboxworld.content

import com.pico.spatial.core.math.Vector3

// The back of the villa pond is forest scenery. The two edges meet beside
// the island planting; the western arm leaves the pavilion aisle accessible.
private fun villaTreeClearance(x: Float, z: Float): Float =
    maxOf(.12f - x, (z + .62f + .23f*x) / 1.026f)

/** Full neighbouring rings belong to the camera. Walking and pickups use a smaller connected graph. */
internal fun WorldTerrain.playableInterior(figure: String): WorldTerrain {
    val rings = when (figure) {
        "niu-lai" -> 12
        "chill-guy" -> 6
        "ballerina-capuccina" -> 2 // Narrow carpet and lounge aisle already exclude the rail and furniture.
        "tung-tung-tung" -> 3
        "secret-capybara-toilet", "tralalero-tralala" -> 2
        else -> 1
    }
    var inside = BooleanArray(cells.size) { true }
    var upperPath: BooleanArray? = null
    repeat(rings) { ring ->
        val previous = inside
        inside = BooleanArray(cells.size) { i ->
            val links = cells[i].links
            previous[i] && links.all { it >= 0 && previous[it] } && (0..1).all { x ->
                (2..3).all { z ->
                    val corner = cells[links[x]].links[z]
                    corner >= 0 && previous[corner] && corner == cells[links[z]].links[x]
                }
            }
        }
        // The narrow stone path climbs between the two dry pastures. Reserve three
        // walkable rings there. Keep the narrower uphill route connected to both pastures.
        if (figure == "niu-lai" && ring == 2) {
            upperPath = BooleanArray(cells.size) { i ->
                val c = cells[i]
                inside[i] && !c.water.isFinite() && (c.ix + .5f)*cell in -5.9f..-2.22f &&
                    (c.iz + .5f)*cell in -1.8f..0.5f
            }
        }
    }
    upperPath?.let { path -> for (i in inside.indices) if (path[i]) inside[i] = true }
    val villa = figure == "tung-tung-tung"
    fun treeClearance(c: WorldCell) = villaTreeClearance((c.ix+.5f)*cell, (c.iz+.5f)*cell)
    if (villa) {
        // Keep the whole playable cell on the approach side, even when a
        // diagonal stick movement or a tap ends at its far corner.
        for (i in cells.indices) if (treeClearance(cells[i]) <= cell*.7072f) inside[i] = false
    }
    // Erosion may disconnect thin bridges. Choose one continuous course.
    var course = emptyList<Int>()
    for (i in cells.indices) {
        if (!inside[i]) continue
        val component = arrayListOf(i)
        inside[i] = false
        var cursor = 0
        while (cursor < component.size) {
            for (j in cells[component[cursor++]].links) if (j >= 0 && inside[j]) {
                inside[j] = false
                component.add(j)
            }
        }
        if (component.size > course.size) course = component
    }
    require(course.size > WORLD_PICKUPS) { "No playable interior for $figure" }
    val ids = IntArray(cells.size) { -1 }
    course.forEachIndexed { local, source -> ids[source] = local }
    val walk = course.map { source ->
        val c = cells[source]
        c.copy(links = IntArray(4) { d -> c.links[d].let { if (it < 0) -1 else ids[it] } })
    }
    fun distance(a: WorldCell, b: WorldCell): Int {
        val dx = a.ix-b.ix
        val dz = a.iz-b.iz
        return dx*dx + dz*dz
    }
    val swimEntry = figure in setOf("secret-capybara-toilet","niu-lai","tralalero-tralala")
    fun usableEntry(i: Int): Boolean {
        if (walk[i].water.isFinite() != cells[spawnIndex].water.isFinite()) return false
        if (!swimEntry) return true
        if (-1 in walk[i].links) return false
        var j = i
        while (j >= 0) {
            if (walk[j].water - walk[j].ground >= .26f) return true
            j = walk[j].links[1]
        }
        return false
    }
    // This landing on Niu Lai's path has room for the chase camera on the uphill side.
    val entryTarget = if (figure == "niu-lai") cells[spawnIndex].copy(ix = -23, iz = -6) else cells[spawnIndex]
    val start = walk.indices.filter(::usableEntry).minBy { distance(walk[it], entryTarget) }
    // Leave an additional approach area around each item, measured from the new walking boundary.
    var eligible = BooleanArray(walk.size) { true }
    val approachRings = when (figure) {
        "secret-capybara-toilet" -> 6
        "bananito", "niu-lai", "tralalero-tralala", "ballerina-capuccina" -> 1
        else -> 3
    }
    repeat(approachRings) {
        val next = BooleanArray(walk.size) { i -> eligible[i] && walk[i].links.all { it >= 0 && eligible[it] } }
        if (next.count { it } >= WORLD_PICKUPS * 2) eligible = next
    }
    if (villa) {
        // Keep a further half metre in capture space between logs and foliage.
        for (i in walk.indices) if (treeClearance(walk[i]) < .55f) eligible[i] = false
    }
    // Keep the castle start on the chosen deck and leave space to begin the round.
    val spot = if (figure == "strawberlina") Vector3(.3424267f, -1.05f, -.79380137f) else null
    val startDeck = spot?.let(::hitCell)
    if (spot != null && startDeck != null && ids[startDeck] >= 0) {
        val ground = bedAt(startDeck, spot.x, spot.z)
        for ((i, site) in walk.withIndex()) {
            val dx = ((site.ix + .5f) * cell - spot.x) * WORLD_SCALE
            val dz = ((site.iz + .5f) * cell - spot.z) * WORLD_SCALE
            val dy = (site.ground + .22f - ground) * WORLD_SCALE
            if (dx*dx + dz*dz <= WORLD_PICKUP_RADIUS * WORLD_PICKUP_RADIUS && dy in -.13f..(ACTOR_HEIGHT + .18f))
                eligible[i] = false
        }
    }
    val choices = walk.indices.filter { eligible[it] && it != start }
    require(choices.size >= WORLD_PICKUPS) { "Insufficient interior pickup sites for $figure" }
    if (figure == "ballerina-capuccina") {
        val available = choices.toMutableSet()
        val beans = pickupCells.map { source ->
            val site = cells[source]
            val nearest = available.minBy { distance(walk[it], site) }
            available.remove(nearest)
            nearest
        }
        return interiorTerrain(walk, beans, start, course.toIntArray())
    }
    if (figure == "niu-lai") {
        // Snap the authored shore and lake sites to approachable cells after any future resurvey.
        val available = choices.toMutableSet()
        val flowers = valleyFlowers.map { site ->
            val index = available.minBy { i ->
                val dx = walk[i].ix - site.ix
                val dz = walk[i].iz - site.iz
                dx*dx + dz*dz
            }
            available.remove(index)
            index
        }
        return interiorTerrain(walk, flowers, start, course.toIntArray())
    }
    val nearest = IntArray(walk.size) { distance(walk[it],walk[start]) }
    val picks = mutableListOf<Int>()
    fun add(pick: Int) {
        picks.add(pick)
        for (i in choices) nearest[i] = minOf(nearest[i], distance(walk[i],walk[pick]))
        nearest[pick] = -1
    }
    for (source in pickupCells) {
        val local = ids[source]
        if (local >= 0 && eligible[local] && local != start) add(local)
    }
    if (figure == "bananito") {
        // Keep the authored counter displays represented after moving edge bananas inland.
        for (band in listOf(-.81f..-.48f, -.04f..0.28f)) {
            fun onCounter(i: Int) = (walk[i].ix+.5f)*cell > -1.1f && (walk[i].iz+.5f)*cell in band
            while (picks.size < WORLD_PICKUPS && picks.count(::onCounter) < 2) {
                val next = choices.filter(::onCounter).maxByOrNull { nearest[it] } ?: break
                if (nearest[next] <= 0) break
                add(next)
            }
        }
    }
    while (picks.size < WORLD_PICKUPS) add(choices.maxBy { nearest[it] })
    if (spot != null && startDeck != null && ids[startDeck] >= 0) {
        val grounded = Vector3(spot.x, bedAt(startDeck, spot.x, spot.z), spot.z)
        return interiorTerrain(walk, picks, ids[startDeck], course.toIntArray(), grounded)
    }
    return interiorTerrain(walk, picks, start, course.toIntArray())
}
