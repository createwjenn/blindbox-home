package com.jenn.blindboxworld.content

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Vector3
import java.io.DataInputStream
import kotlin.math.*

/** Moving swell and wind chop over a surveyed, feathered coastal footprint. */
internal class CoastalWaves(data: DataInputStream, beach: Boolean) : WaterLayer {
    private val width = data.readInt()
    private val height = data.readInt()
    private val x0 = data.readFloat()
    private val z0 = data.readFloat()
    private val spacing = data.readFloat()
    private val mask = ByteArray(width*height).also(data::readFully)
    private val count = mask.count { it.toInt() != 0 }
    override val positions = FloatArray(count*3)
    override val uv = FloatArray(count*2)
    private val repeats = if (beach) .21f else .48f
    override val rgba = ByteArray(count*4)
    private val base = FloatArray(count)
    private val opacity = FloatArray(count)
    private val shallows = FloatArray(count)
    private val swell = WavePhase(count)
    private val cross = WavePhase(count)
    private val ripple = WavePhase(count)
    private val current = WavePhase(count)
    private val amplitude = if (beach) .065f else .018f
    private val rate = if (beach) 1.28f else 1.08f
    private val indices: IntArray
    private val bounds: BoundingBox

    init {
        val grid = IntArray(mask.size) { -1 }
        val scale = if (beach) 1f else 2.15f
        var v = 0
        for (i in mask.indices) {
            if (mask[i].toInt() == 0) continue
            grid[i]=v
            val x=x0+(i%width)*spacing
            val z=z0+(i/width)*spacing
            base[v]=data.readFloat()
            opacity[v]=data.readFloat()
            val shore=data.readFloat()*scale
            val u=x*scale
            val w=z*scale
            shallows[v]=exp(-shore*.85f)
            positions[3*v]=x
            positions[3*v+2]=z
            // Positive time brings each leading crest toward the shallows.
            swell.set(v, shore*3.1f+.46f*sin(u*.70f+w*.28f))
            cross.set(v, .94f*u+2.7f*w+.5f*sin(.8f*u))
            ripple.set(v, -3.2f*u+4.8f*w+1.3f*sin(.63f*w-.3f*u))
            current.set(v, 1.15f*u-.65f*w+.9f*sin(.8f*w+.2f*u))
            v++
        }
        val triangles=IntArray(count*6)
        var n=0
        for (i in 0 until grid.size-width-1) {
            if (i%width==width-1) continue
            val a=grid[i]; val b=grid[i+width]; val c=grid[i+1]; val d=grid[i+width+1]
            if (a>=0 && b>=0 && c>=0) { triangles[n++]=a; triangles[n++]=b; triangles[n++]=c }
            if (b>=0 && c>=0 && d>=0) { triangles[n++]=c; triangles[n++]=b; triangles[n++]=d }
        }
        indices=triangles.copyOf(n)
        val lo=base.min(); val hi=base.max()
        val hx=spacing*(width-1)/2; val hz=spacing*(height-1)/2
        bounds=BoundingBox(Vector3(x0+hx,(lo+hi)/2,z0+hz),Vector3(hx,(hi-lo)/2+amplitude*4,hz))
        shade(0f,SwimWake())
    }

    override fun shade(seconds: Float, wake: SwimWake) {
        swell.time(seconds*rate); cross.time(-seconds*rate*1.23f)
        ripple.time(seconds*rate*1.83f); current.time(-seconds*.39f)
        val flowX = (seconds*.025f)%1f
        val flowZ = (seconds*.014f)%1f
        for (i in base.indices) {
            val a=swell.value(i); val b=cross.value(i); val c=ripple.value(i)
            val drift=current.value(i)
            val crest=(a*.72f+b*.28f)
            val breaking=((crest-.48f)*2.65f).coerceIn(0f,1f)*shallows[i]
            val foam=breaking*((c+.55f*drift+.65f)*.9f).coerceIn(.08f,1f)
            val glint=((.49f*b+.51f*c-.26f)*1.65f).coerceIn(0f,1f)
            val light=glint*glint
            val crestLight=light*.65f+foam*(1f-light*.65f)
            val shallow=shallows[i]
            // Slowly advect the short wind ripples through the longer swells.
            uv[2*i] = positions[3*i]*repeats+flowX+.025f*b+.013f*drift
            uv[2*i+1] = positions[3*i+2]*repeats+flowZ+.027f*a+.018f*c
            val red=36f+53f*shallow+7f*drift
            val green=160f+52f*shallow+10f*a
            val blue=182f+41f*shallow+8f*b
            rgba[4*i]=(red+(244f-red)*crestLight).toInt().toByte()
            rgba[4*i+1]=(green+(253f-green)*crestLight).toInt().toByte()
            rgba[4*i+2]=(blue+(251f-blue)*crestLight).toInt().toByte()
            rgba[4*i+3]=(opacity[i]*(98f+71f*light+84f*foam)).toInt().toByte()
            // Ride slightly above the static colour baked into the water itself.
            positions[3*i+1]=base[i]+amplitude*(1.32f+.68f*a+.22f*b+.10f*c)
        }
    }

    override fun createMesh() = createWaterMesh(positions,rgba,indices,bounds,"Coastal swells",uv)

    private class WavePhase(n: Int) {
        private val s=FloatArray(n)
        private val c=FloatArray(n)
        private var st=0f
        private var ct=1f
        fun set(i: Int, phase: Float) { s[i]=sin(phase); c[i]=cos(phase) }
        fun time(t: Float) { st=sin(t); ct=cos(t) }
        fun value(i: Int)=s[i]*ct+c[i]*st
    }
}
