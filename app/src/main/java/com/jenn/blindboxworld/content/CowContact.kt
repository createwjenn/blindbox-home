package com.jenn.blindboxworld.content

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/** A movable box in valley-local units, using the same model bounds as its PICO collider. */
internal class CowBody(
    val homeX: Float, val homeY: Float, val homeZ: Float, val heading: Float, val afloat: Boolean,
    private val centerX: Float, private val centerZ: Float,
    private val halfX: Float, private val halfZ: Float, private val bottom: Float, private val top: Float,
) {
    var x = homeX
        private set
    var z = homeZ
        private set
    var yaw = heading
        private set
    private var targetX = 0f
    private var targetZ = 0f
    private var shiftX = 0f
    private var shiftZ = 0f
    private var hold = 0f

    fun overlaps(px: Float, feet: Float, pz: Float, radius: Float = .105f,
                 atX: Float = x, atZ: Float = z, angle: Float = yaw): Boolean {
        if (abs(px-atX) > 1f || abs(pz-atZ) > 1f ||
            feet > homeY+top+.025f || feet+ACTOR_HEIGHT/WORLD_SCALE < homeY+bottom-.025f) return false
        val radians = angle * (Math.PI.toFloat()/180f)
        val c = cos(radians)
        val s = sin(radians)
        val dx = px-atX
        val dz = pz-atZ
        val ex = (abs(dx*c-dz*s-centerX)-halfX).coerceAtLeast(0f)
        val ez = (abs(dx*s+dz*c-centerZ)-halfZ).coerceAtLeast(0f)
        return ex*ex+ez*ez < radius*radius
    }

    fun bump(px: Float, pz: Float, dirX: Float, dirZ: Float) {
        val strength = hypot(dirX,dirZ)
        if (strength < .0001f) return
        if (hold <= 0f) {
            val forwardX = dirX/strength
            val forwardZ = dirZ/strength
            val side = if ((x-px)*-forwardZ+(z-pz)*forwardX >= 0f) 1f else -1f
            val travel = if (afloat) .24f else .075f
            targetX = travel*(.42f*forwardX-.90f*side*forwardZ)
            targetZ = travel*(.42f*forwardZ+.90f*side*forwardX)
        }
        hold = .55f
    }

    fun update(dt: Float, driftX: Float, driftZ: Float, angle: Float, px: Float, feet: Float, pz: Float) {
        hold = (hold-dt).coerceAtLeast(0f)
        val pushing = hold > 0f
        val blend = 1f-exp(-dt * if (pushing) 9f else 2.3f)
        val sx = shiftX+((if (pushing) targetX else 0f)-shiftX)*blend
        val sz = shiftZ+((if (pushing) targetZ else 0f)-shiftZ)*blend
        val nx = homeX+sx+driftX
        val nz = homeZ+sz+driftZ
        // A returning or rocking cow must also respect a stationary player.
        if (overlaps(px,feet,pz,atX=nx,atZ=nz,angle=angle)) return
        shiftX=sx
        shiftZ=sz
        x=nx
        z=nz
        yaw=angle
    }
}

internal class CowContacts(val bodies: List<CowBody>) {
    var playerX = Float.POSITIVE_INFINITY
        private set
    var playerZ = Float.POSITIVE_INFINITY
        private set
    var playerFeet = 0f
        private set

    fun track(x: Float, feet: Float, z: Float) {
        playerX=x
        playerFeet=feet
        playerZ=z
    }

    fun hit(x: Float, feet: Float, z: Float, dx: Float, dz: Float): Boolean {
        val cow = bodies.firstOrNull { it.overlaps(x,feet,z) } ?: return false
        cow.bump(playerX,playerZ,dx,dz)
        return true
    }
}
