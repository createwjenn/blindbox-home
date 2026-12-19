package com.jenn.blindboxworld.content

import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3

/** The active placement frame has no hit target. Only Place here commits it. */
internal class PlacementOutline(parent: Entity, item: Furnishing, pose: DecorPose, clear: Boolean) {
    private val root = Entity()
    private val mesh = MeshResource.createBox(Vector3.ONE, 0f)
    private val material = glowMaterial(if (clear) Color4(.90f,.94f,1f,1f) else Color4(1f,.24f,.13f,1f))
    init {
        root.components.set(TransformComponent())
        parent.addChild(root)
        val a = pose.at
        root.place(a.x,a.y+(if (item.wall) 0f else item.height/2)+.008f,a.z,yaw=pose.yaw)
        val w=pose.wallWidth(item); val h=pose.wallHeight(item); val d=item.depth
        fun edge(x:Float,y:Float,z:Float,sx:Float,sy:Float,sz:Float) {
            val e = Entity()
            e.components.set(TransformComponent().apply {
                setPosition(Vector3(x,y,z))
                setScaleVector(Vector3(sx,sy,sz))
            })
            e.components.set(ModelComponent(mesh,material))
            root.addChild(e)
        }
        // The short tab marks the front, including on a square footprint after a half turn.
        if (!item.wall) edge(0f,h*.5f,d*.5f+.06f,.045f,.025f,.12f)
        else when (pose.wallTurns) {
            0 -> edge(0f,h*.5f,d*.5f,.08f,.035f,.018f)
            1 -> edge(-w*.5f,0f,d*.5f,.035f,.08f,.018f)
            2 -> edge(0f,-h*.5f,d*.5f,.08f,.035f,.018f)
            3 -> edge(w*.5f,0f,d*.5f,.035f,.08f,.018f)
        }
        for (i in listOf(-.5f,.5f)) for (j in listOf(-.5f,.5f)) {
            edge(0f,i*h,j*d,w,.012f,.012f)
            edge(i*w,0f,j*d,.012f,h,.012f)
            edge(i*w,j*h,0f,.012f,.012f,d)
        }
    }
    fun close() { root.releaseScene(); mesh.close(); material.close() }
}
