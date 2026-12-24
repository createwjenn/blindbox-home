package com.jenn.blindboxworld.content

import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.MeshInstancesResource
import com.pico.spatial.core.math.Transform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3

internal class GlobeStock private constructor(
    private val mix: GlobeMix,
    private val batches: List<Batch>,
) {
    private class Batch(val resource: MeshInstancesResource, val pieces: List<GlobeMix.Piece>) {
        val ids = pieces.indices.map { it.toString() }
    }

    companion object {
        suspend fun mount(machine: Entity): GlobeStock {
            // Settle the pile before touching the scene. Each kind shares one set of meshes
            // and materials, even while the individual pieces are moving inside the globe.
            val mix = withContext(Dispatchers.Default) { GlobeMix() }
            val batches = mutableListOf<Batch>()
            try {
                for ((kind, pieces) in mix.pieces.groupBy { it.kind }) {
                    val stock = Entity.loadSuspend("asset://props/globe/${kind.model}.glb")
                    stock.setName("globeStock")
                    machine.addChild(stock)
                    val instances = pieces.mapIndexed { index, piece ->
                        MeshInstancesResource.Instance(index.toString(), piece.pose())
                    }
                    val batch = MeshInstancesResource.create(kind.model, instances)
                    batches.add(Batch(batch, pieces))
                    // Imported primitives may be split into separate children by the GLB loader.
                    fun bind(entity: Entity) {
                        entity.components[ModelComponent::class.java]?.meshInstances = batch
                        entity.getChildren().forEach(::bind)
                    }
                    bind(stock)
                }
                return GlobeStock(mix, batches)
            } catch (failure: Throwable) {
                batches.forEach { it.resource.close() }
                throw failure
            }
        }

        private fun GlobeMix.Piece.pose() = Transform(
            Vector3(x, GlobeMix.CENTER_Y + y, z), EulerAngles(pitch, yaw, 0f),
            Vector3(kind.scale, kind.scale, kind.scale),
        )
    }

    fun close() { batches.forEach { it.resource.close() } }

    private fun render() {
        for (batch in batches) batch.pieces.forEachIndexed { index, piece ->
            batch.resource.update(batch.ids[index], piece.pose())
        }
    }

    private var moving = false

    /** The paid coin powers the jet until the crank releases the prize. */
    suspend fun animate(powered: Boolean) {
        if (powered) {
            moving = true
            mix.start()
        } else if (!moving) return
        var simulated = 0f
        var accumulator = 0f
        var last = withFrameNanos { it }
        while (powered || simulated < GlobeMix.SETTLE_SECONDS) {
            val now = withFrameNanos { it }
            accumulator += ((now-last)*1e-9f).coerceAtMost(.08f)
            last = now
            if (accumulator < GlobeMix.DT) continue
            while (accumulator >= GlobeMix.DT) {
                mix.step(simulated, powered)
                simulated += GlobeMix.DT
                accumulator -= GlobeMix.DT
            }
            render()
        }
        moving = false
    }
}
