package com.jenn.blindboxworld.content

import android.content.Context
import androidx.compose.runtime.withFrameNanos
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin

private const val VALLEY_ASSETS = "worlds/niu-lai/valley"

internal class ValleyCattle private constructor(private val models: List<Entity>, val contacts: CowContacts) {
    companion object {
        suspend fun attach(world: Entity, context: Context): ValleyCattle {
            val spec = withContext(Dispatchers.IO) {
                context.assets.open("$VALLEY_ASSETS/cattle.json").bufferedReader().use { JSONArray(it.readText()) }
            }
            val models = mutableListOf<Entity>()
            val bodies = mutableListOf<CowBody>()
            for (i in 0 until spec.length()) {
                val entry = spec.getJSONObject(i)
                val asset = entry.getString("asset")
                val model = Entity.loadSuspend("asset://$VALLEY_ASSETS/$asset.glb")
                model.setName(asset)
                val bounds = model.getVisualBounds(model, recursive=true, enabledOnly=false)
                require(!bounds.isEmpty()) { "Empty cow model: $asset" }
                val size = bounds.size
                val center = bounds.center
                model.components.set(CollisionComponent(collisionShape=listOf(
                    ShapeResource.createBox(size).offsetByTranslation(center)
                ), physicsMaterial=PhysicsMaterialResource()))
                val body = CowBody(entry.getDouble("x").toFloat(), entry.getDouble("y").toFloat(),
                    entry.getDouble("z").toFloat(), entry.getDouble("yaw").toFloat(), entry.getBoolean("afloat"),
                    center.x, center.z, size.x*.5f, size.z*.5f, center.y-size.y*.5f, center.y+size.y*.5f)
                model.place(body.x,body.homeY,body.z,yaw=body.yaw)
                check(world.addChild(model)) { "Could not mount $asset" }
                models.add(model)
                bodies.add(body)
            }
            return ValleyCattle(models,CowContacts(bodies))
        }
    }

    suspend fun animate(world: Entity, water: ValleyLake) {
        val positions = water.surfaceForCattle()
        fun nearest(x: Float, z: Float): Int =
            3 * (0 until positions.size / 3).minBy { i ->
                val dx = positions[3*i]-x
                val dz = positions[3*i+2]-z
                dx*dx+dz*dz
            }
        val samples = contacts.bodies.map { cow ->
            if (cow.afloat) {
                val a = Math.toRadians(cow.heading.toDouble()).toFloat()
                val dx = .23f*cos(a)
                val dz = -.23f*sin(a)
                intArrayOf(nearest(cow.x,cow.z),nearest(cow.x+dx,cow.z+dz),nearest(cow.x-dx,cow.z-dz))
            } else null
        }
        val start = withFrameNanos { it }
        var previous = start
        while (world.valid) {
            val now = withFrameNanos { it }
            if (now-previous < 33_000_000L) continue
            val dt = ((now-previous)*1e-9f).coerceAtMost(.1f)
            previous = now
            val t = (now-start)*1e-9f
            for ((i,cow) in contacts.bodies.withIndex()) {
                val phase = t*.34f+i*2.1f
                val sample = samples[i]
                var y = cow.homeY
                var pitch = 0f
                var roll = 0f
                val drift = if (sample == null) 0f else 1f
                if (sample != null) {
                    val (center,nose,tail) = sample
                    y = positions[center+1]
                    roll = Math.toDegrees(atan((positions[nose+1]-positions[tail+1])/.46f).toDouble()).toFloat()
                    pitch = 1.2f*sin(phase*1.9f)
                }
                val oldX = cow.x
                val oldZ = cow.z
                cow.update(dt,drift*.085f*sin(phase),drift*.055f*cos(phase),
                    cow.heading+drift*6f*sin(phase*.73f),contacts.playerX,contacts.playerFeet,contacts.playerZ)
                if (!cow.afloat && cow.x == oldX && cow.z == oldZ) continue
                models[i].place(cow.x,y,cow.z,yaw=cow.yaw,pitch=pitch,roll=roll)
            }
        }
    }
}
