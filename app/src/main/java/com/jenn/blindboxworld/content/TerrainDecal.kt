package com.jenn.blindboxworld.content

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import java.io.DataInputStream
import kotlin.math.*

/** Sampled mesh heights in capture space, with the navigation deck as a fallback in scan gaps. */
internal class DecalGround(input: DataInputStream) {
    private val width = input.readInt()
    private val height = input.readInt()
    private val x0 = input.readFloat()
    private val z0 = input.readFloat()
    private val spacing = input.readFloat()
    private val mm = ShortArray(width * height) { input.readShort() }

    fun sample(x: Float, z: Float, fallback: Float): Float {
        val u = (x-x0)/spacing
        val v = (z-z0)/spacing
        val i = floor(u).toInt()
        val j = floor(v).toInt()
        if (i !in 0 until width-1 || j !in 0 until height-1) return fallback
        fun y(k: Int): Float = if (mm[k] == Short.MIN_VALUE) fallback else mm[k] * .001f
        val k = j*width+i
        val ax = u-i
        val az = v-j
        return (y(k)*(1-ax)+y(k+1)*ax)*(1-az) + (y(k+width)*(1-ax)+y(k+width+1)*ax)*az
    }
}

/** Annulus in the rotating world's local XZ plane, with every band draped over the ground. */
internal class TerrainDecal(val terrain: WorldTerrain, parent: Entity, private val style: Style) {
    enum class Style { GAZE, DESTINATION, SHADOW }
    private val rings = when (style) {
        Style.GAZE -> floatArrayOf(0f,.077f,.078f,.50f,1f)
        Style.DESTINATION -> floatArrayOf(0f,.48f,.77f,.86f,.89f,.935f,.98f,1f)
        Style.SHADOW -> floatArrayOf(0f,.18f,.42f,.65f,.85f,1f)
    }
    private val count = if (style == Style.SHADOW) 16 else 40
    private val xy = FloatArray(count*rings.size*2)
    private val xyz = FloatArray(count*rings.size*3)
    private val mesh: MeshResource
    val entity = Entity()
    private var oldX = Float.NaN
    private var oldZ = Float.NaN
    private var oldRadius = Float.NaN
    private var oldCell = -1

    init {
        val opacity = when (style) {
            Style.GAZE -> floatArrayOf(1f,1f,.30f,.30f,.30f)
            Style.DESTINATION -> floatArrayOf(.13f,.05f,0f,.06f,.96f,.96f,.06f,0f)
            Style.SHADOW -> floatArrayOf(.53f,.46f,.32f,.19f,.052f,0f)
        }
        val rgba = ByteArray(count*rings.size*4) { -1 }
        val indices = ArrayList<Int>()
        for (i in 0 until count) for (j in rings.indices) {
            val k = i*rings.size+j
            val a = 2*PI*i/count
            xy[2*k] = cos(a).toFloat()*rings[j]
            xy[2*k+1] = sin(a).toFloat()*rings[j]
            rgba[4*k+3] = (255*opacity[j]).roundToInt().toByte()
            if (j < rings.lastIndex) {
                val n = ((i+1)%count)*rings.size+j
                indices.addAll(listOf(k,n,n+1,k,n+1,k+1))
            }
        }
        mesh = createWaterMesh(xyz,rgba,indices.toIntArray(),
            BoundingBox(Vector3(0f,0f,0f),Vector3(.3f,.65f,.3f)), "Terrain pointer")
        val ink = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setBaseColor(if (style == Style.SHADOW) Color4(.054f,.022f,.027f,1f) else Color4.WHITE)
            setCullingMode(MaterialCullingMode.NONE)
            setApplyToneMapping(false); setDepthWrite(false)
        }
        entity.components.set(TransformComponent())
        entity.components.set(ModelComponent(mesh,ink))
        parent.addChild(entity)
        entity.enabled = false
    }

    fun show(at: GroundPoint, radius: Float) = show(at.cell, at.x, at.z, radius)

    fun show(cell: Int, centerX: Float, centerZ: Float, radius: Float) {
        if (!entity.enabled) entity.enabled = true
        if (abs(centerX-oldX)<.0005f && abs(centerZ-oldZ)<.0005f &&
            abs(radius-oldRadius)<.00025f && oldCell == cell) return
        oldX=centerX; oldZ=centerZ; oldRadius=radius; oldCell=cell
        val base = terrain.surfaceHeight(cell,centerX,centerZ)
        for (i in 0 until xy.size/2) {
            val dx = xy[2*i]*radius
            val dz = xy[2*i+1]*radius
            val x = centerX+dx
            val z = centerZ+dz
            // The orchard has a continuous surveyed height field. Sample it directly
            // for the moving shadow, without a navigation search at every vertex.
            val y = if (style == Style.SHADOW) terrain.decalGround?.sample(x,z,base) ?: base
            else {
                val deck = terrain.nextCell(cell,x,z).takeIf { it >= 0 }
                    ?: terrain.hitCell(Vector3(x,base,z)) ?: cell
                val nav = terrain.surfaceHeight(deck,x,z)
                terrain.decalGround?.sample(x,z,nav) ?: nav
            }
            xyz[3*i]=dx; xyz[3*i+1]=y-base+if (style == Style.SHADOW) .003f else .006f; xyz[3*i+2]=dz
        }
        mesh.updateRawMeshVertexBuffer(0) { it.asFloatBuffer().put(xyz); true }
        entity.place(centerX,base,centerZ)
    }
}
