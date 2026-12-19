package com.jenn.blindboxworld.content

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.jenn.blindboxworld.R
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import java.text.DateFormat
import java.util.Date

/** Flat lettering rendered by the room renderer, including the first frame after entry. */
internal class RoomSign(parent: Entity, name: String, width: Float, height: Float) : AutoCloseable {
    private val w = width / 2
    private val h = height / 2
    private val mesh = createWaterMesh(
        floatArrayOf(-w,h,0f, -w,-h,0f, w,-h,0f, w,h,0f), ByteArray(16) { -1 },
        intArrayOf(0,1,2, 0,2,3), BoundingBox(Vector3.ZERO, Vector3(w,h,.001f)), name,
        // The SDK uploads Android bitmaps with their top row at V=1.
        floatArrayOf(0f,1f, 0f,0f, 1f,0f, 1f,1f)
    )
    private val ink = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4.WHITE)
        setApplyToneMapping(false)
        setDepthWrite(false)
    }
    private var texture: TextureResource? = null
    val entity = Entity().apply {
        setName(name)
        components.set(TransformComponent())
        components.set(ModelComponent(mesh, ink))
        parent.addChild(this)
    }

    private var displayed: Any? = null

    fun show(key: Any, render: () -> Bitmap) {
        if (displayed == key) return
        val next = TextureResource.create(render())
        ink.setBaseColorTexture(next)
        texture?.close()
        texture = next
        displayed = key
    }

    override fun close() {
        entity.releaseScene()
        ink.close()
        texture?.close()
        mesh.close()
    }
}

internal fun placardTime(unboxedAt: Long?, roomClock: String): String {
    if (unboxedAt == null || unboxedAt <= 0) return "Room time · $roomClock"
    return "Unboxed on " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(unboxedAt))
}

private fun signBitmap(width: Int, height: Int, draw: Canvas.(Paint) -> Unit): Bitmap =
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).draw(Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }

private fun Canvas.line(text: String, left: Float, right: Float, centerY: Float, size: Float, color: Int,
                        paint: Paint, bold: Boolean = false, centered: Boolean = false) {
    paint.color = color
    paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    paint.textSize = size
    val measured = paint.measureText(text)
    if (measured > right-left) paint.textSize *= (right-left)/measured
    val x = if (centered) (right+left-paint.measureText(text))/2 else left
    drawText(text, x, centerY-(paint.ascent()+paint.descent())/2, paint)
}

internal fun placardImage(title: String, time: String) = signBitmap(960, 320) { p ->
    // An ivory insert keeps the small lettering legible even in the night lighting variant.
    p.color = Color.rgb(241,239,229)
    drawRoundRect(0f,0f,960f,320f,12f,12f,p)
    line(title,34f,926f,104f,91f,Color.rgb(27,25,23),p,bold=true)
    line(time,34f,926f,221f,49f,Color.rgb(50,46,43),p)
}

internal fun emptyStandQuestionImage() = signBitmap(256, 256) { p ->
    p.typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
    p.textSize = 246f
    p.textAlign = Paint.Align.CENTER
    val bounds = android.graphics.Rect()
    p.getTextBounds("?", 0, 1, bounds)
    val baseline = 128f - bounds.exactCenterY()
    p.style = Paint.Style.STROKE
    p.strokeJoin = Paint.Join.ROUND
    p.strokeWidth = 11f
    p.color = Color.rgb(77, 51, 35)
    drawText("?", 128f, baseline, p)
    p.style = Paint.Style.FILL
    p.color = Color.rgb(255, 220, 145)
    drawText("?", 128f, baseline, p)
}

internal fun roomButtonImage(label: String) = signBitmap(640,152) { p ->
    p.color = Color.rgb(239,234,220)
    drawRoundRect(0f,0f,640f,152f,76f,76f,p)
    p.color = Color.rgb(33,30,28)
    drawRoundRect(4f,4f,636f,148f,72f,72f,p)
    line(label,30f,610f,74f,79f,Color.WHITE,p,bold=true,centered=true)
}

internal fun accessoryReceiptImage(item: String, message: String) = signBitmap(1024,180) { p ->
    p.color = Color.argb(236, 38, 33, 31)
    drawRoundRect(0f,0f,1024f,180f,46f,46f,p)
    line(item,32f,992f,52f,60f,Color.rgb(255,216,133),p,bold=true,centered=true)
    line(message,32f,992f,124f,49f,Color.WHITE,p,centered=true)
}

internal fun bankImage(context: Context, coins: Int) = signBitmap(432,144) { p ->
    p.color = Color.rgb(48,40,35)
    drawRoundRect(0f,0f,432f,144f,72f,72f,p)
    context.getDrawable(R.drawable.shop_coin)?.apply {
        setBounds(21,18,132,129)
        draw(this@signBitmap)
    }
    line(coins.toString(),143f,398f,72f,97f,Color.WHITE,p,bold=true,centered=true)
}

internal fun placeStandPlacard(entity: Entity, furnishing: RoomFurnishing) {
    val pose = furnishing.visualPose("stand")
    val (dx,dz) = rotY(0f,.315f,pose.yaw)
    entity.place(pose.at.x+dx, pose.at.y+.54f, pose.at.z+dz, yaw=pose.yaw, pitch=-10f)
    entity.enabled = furnishing.visibleAtAim("stand")
}
