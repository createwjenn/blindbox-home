package com.jenn.blindboxworld.content

import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Vector3
import java.io.DataInputStream
import kotlin.math.*

internal enum class WaterCapture { VALLEY, VILLA, TEMPLE, GARDEN }

/** Reflect the registered capture about the moving water normal at each shoreline sample. */
internal class ValleyLake(data: DataInputStream, private val capture: WaterCapture = WaterCapture.VALLEY,
                         private val eye: () -> Vector3?) : WaterLayer {
    private val columns = data.readInt()
    private val rows = data.readInt()
    private val mask = ByteArray(columns * rows).also(data::readFully)
    private val count = mask.count { it.toInt() != 0 }
    override val positions = FloatArray(count * 3)
    override val uv = FloatArray(count * 2)
    override val rgba = ByteArray(count * 4)
    private val level = FloatArray(count)
    private val edge = FloatArray(count)
    private val impact = FloatArray(count)
    private val indices: IntArray
    private var lastEye = Vector3(0f, 0f, 0f)

    // A short history lets ripples travel away from each contact after the swimmer moves on.
    private val contactX = FloatArray(4)
    private val contactZ = FloatArray(4)
    private val contactTime = FloatArray(4) { -10f }
    private val contactStrength = FloatArray(4)
    private var nextContact = 0
    private var lastContact = -10f

    init {
        val grid = IntArray(mask.size) { -1 }
        var n = 0
        for (i in mask.indices) {
            if (mask[i].toInt() == 0) continue
            grid[i] = n
            for (j in 0..2) positions[n*3+j] = data.readFloat()
            level[n] = positions[n*3+1]
            edge[n] = data.readFloat()
            impact[n] = data.readFloat()
            n++
        }
        val faces = IntArray(count * 6)
        var k = 0
        for (i in 0 until grid.size-columns-1) {
            if (i % columns == columns-1) continue
            val a = grid[i]; val b = grid[i+1]; val c = grid[i+columns]; val d = grid[i+columns+1]
            if (minOf(a,b,c)>=0) { faces[k++]=a; faces[k++]=b; faces[k++]=c }
            if (minOf(b,c,d)>=0) { faces[k++]=b; faces[k++]=d; faces[k++]=c }
        }
        indices = faces.copyOf(k)
        shade(0f, SwimWake())
    }

    // Cattle read only completed water frames. Allocate a separate view only when requested.
    private var published: FloatArray? = null
    fun surfaceForCattle(): FloatArray = published ?: positions.copyOf().also { published = it }
    fun publishSurface() { published?.let { positions.copyInto(it) } }
    fun sampleEye() = eye()

    override fun shade(seconds: Float, wake: SwimWake) = shadeAt(seconds, wake, sampleEye())

    fun shadeAt(seconds: Float, wake: SwimWake, view: Vector3?) {
        if (view != null) lastEye = view
        val moving = wake.moving
        if (wake.immersion > 0f && seconds-lastContact >= (if (moving) .23f else .65f)) {
            contactX[nextContact] = wake.x
            contactZ[nextContact] = wake.z
            contactTime[nextContact] = seconds
            contactStrength[nextContact] = wake.immersion * (if (moving) .16f else .045f)
            nextContact = (nextContact + 1) % contactX.size
            lastContact = seconds
        }
        for (i in level.indices) {
            val j = i*3
            val x = positions[j]; val z = positions[j+2]
            val a = 3.1f*x+1.9f*z-2.2f*seconds
            val b = 2.7f*z-1.5f*x+1.54f*seconds
            val c = 8.4f*x-5.7f*z-3.9f*seconds+.85f*sin(b)
            val ca = cos(a)
            val cb = cos(b)
            val cc = cos(c)
            var nx = .033f*ca-.016f*cb+.018f*cc
            var nz = .021f*ca+.028f*cb-.014f*cc
            var windLift = 0f
            if (capture == WaterCapture.VILLA) {
                // Fine capillary waves bend the treeline reflection between the longer swells.
                val phase = 13f*x + 8f*z - 3.2f*seconds + .6f*sin(b)
                val slope = .0025f*cos(phase)
                nx -= 13f*slope
                nz -= 8f*slope
                windLift = .0025f*sin(phase)
            }
            var lift = 0f
            for (k in contactX.indices) {
                val age = seconds-contactTime[k]
                if (age !in 0f..1.25f) continue
                val dx = x-contactX[k]; val dz = z-contactZ[k]
                val d2 = dx*dx+dz*dz
                if (d2 > 1f) continue
                val d = sqrt(d2).coerceAtLeast(.001f)
                val phase = (d - age*.58f)*21f
                if (abs(phase) > 3.14f) continue
                val strength = contactStrength[k]*(1f-age/1.25f)
                val slope = -sin(phase)*strength
                nx += slope*dx/d
                nz += slope*dz/d
                lift += (1f+cos(phase))*strength/21f
            }
            val swell = when (capture) {
                WaterCapture.GARDEN, WaterCapture.VILLA -> .003f
                WaterCapture.TEMPLE -> .005f
                WaterCapture.VALLEY -> .009f
            }
            val y = level[i]+swell*(sin(a)+.48f*sin(b)+.24f*sin(c))+lift+windLift
            positions[j+1] = y
            val vx = lastEye.x-x; val vy = lastEye.y-y; val vz = lastEye.z-z
            val len = sqrt(vx*vx+vy*vy+vz*vz).coerceAtLeast(.001f)
            val dot = (nx*vx+vy+nz*vz)/len
            val reflected = 2f*dot/(1f+nx*nx+nz*nz)
            val rx = reflected*nx-vx/len; val ry = reflected-vy/len; val rz = reflected*nz-vz/len
            // Invert the baked quarter turn before sampling the original horizon.
            if (capture == WaterCapture.GARDEN || capture == WaterCapture.VILLA) {
                // A triangle spanning the back of the pond must interpolate
                // neighbouring reflections, including when the camera turns.
                val divisor = if (ry >= 0f) 1f + ry else sqrt(rx*rx+rz*rz).coerceAtLeast(.001f)
                uv[i*2] = .5f + .5f*rx/divisor
                uv[i*2+1] = .5f + .5f*rz/divisor
            } else {
                uv[i*2] = .5f + (if (capture == WaterCapture.VALLEY) atan2(-rz,-rx) else atan2(rx,-rz))*.15915494f
                uv[i*2+1] = .5f-asin(ry.coerceIn(.015f,1f))*.31830989f
            }
            val incidence = if (capture == WaterCapture.TEMPLE) abs(dot) else dot
            val grazing = (1f-incidence.coerceIn(0f,1f)).pow(3)
            val foam = impact[i]*(.5f+.5f*sin(c+2f*sin(a))).pow(2)
            rgba[4*i] = (149f+60f*grazing+44f*foam).toInt().toByte()
            rgba[4*i+1] = (192f+42f*grazing+20f*foam).toInt().toByte()
            rgba[4*i+2] = (214f+38f*grazing).toInt().toByte()
            // Let the photographed lily pads and temple floor show through at steep angles.
            val opacity = when (capture) {
                WaterCapture.GARDEN -> 94f + 105f*grazing
                WaterCapture.VILLA -> {
                    rgba[4*i] = (220f + 32f*grazing).toInt().toByte()
                    rgba[4*i+1] = (236f + 18f*grazing).toInt().toByte()
                    rgba[4*i+2] = (227f + 26f*grazing).toInt().toByte()
                    47f + 190f*grazing
                }
                WaterCapture.TEMPLE -> {
                    // The scan already contains transmitted light and caustics on the sand.
                    // Keep only a small surface glint, increasing locally around the wake.
                    val above = ((vy + .05f) / .10f).coerceIn(0f, 1f)
                    2f + above * (5f + 18f*grazing) + lift * 1400f
                }
                WaterCapture.VALLEY -> 80f + 116f*grazing
            }
            rgba[4*i+3] = (edge[i]*opacity*(1f-.70f*foam)).toInt().toByte()
        }
    }

    /** Fine, wind-driven highlights travel across the broader mirror swells. */
    fun windLayer(): WaterLayer = object : WaterLayer {
        override val uv = FloatArray(count*2)
        override val rgba = ByteArray(count*4)
        private val xyz = this@ValleyLake.positions.copyOf()
        init {
            for (i in level.indices) {
                xyz[3*i+1] = level[i]+.025f
                rgba[4*i] = 228.toByte(); rgba[4*i+1] = 243.toByte(); rgba[4*i+2] = 252.toByte()
                rgba[4*i+3] = (edge[i]*(53f+47f*impact[i])).toInt().toByte()
            }
            shade(0f, SwimWake())
        }
        override fun shade(seconds: Float, wake: SwimWake) {
            val driftX = (seconds*.027f)%1f
            val driftZ = (seconds*.042f)%1f
            for (i in level.indices) {
                val x = xyz[3*i]; val z = xyz[3*i+2]
                uv[2*i] = x*.26f+driftX+.013f*sin(z*1.6f+seconds*.7f)
                uv[2*i+1] = z*.48f+driftZ+.012f*cos(x*1.2f-seconds*.45f)
            }
        }
        override fun createMesh() = createWaterMesh(xyz,rgba,indices,waterBounds(xyz),"Lake wind ripples",uv)
    }

    override fun createMesh(): MeshResource =
        createWaterMesh(positions, rgba, indices, waterBounds(positions), "Valley lake reflections", uv)
}
