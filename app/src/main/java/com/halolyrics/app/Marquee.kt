package com.halolyrics.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil

/**
 * One line of text. If it is too long, it rests for a while, then slides out on the left while it comes back in from the
 * right, and rests again, round and round.
 */
class Marquee(context: Context, size: Float, color: Int, bold: Boolean = false, private val centered: Boolean = false) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, resources.displayMetrics)
        this.color = color
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private val mask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val gap = context.dp(56)
    private val speed = context.dp(45) / 1000f // per millisecond
    private var length = 0f
    private var since = 0L

    /** A long text stays at its start. */
    var still = false
        set(v) { if (v != field) { field = v; since = 0L; invalidate() } }

    var text = ""
        set(v) {
            if (v == field) return
            field = v
            length = paint.measureText(v)
            contentDescription = v
            since = 0L
            requestLayout()
            invalidate()
        }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(
        resolveSize(ceil(length).toInt() + paddingLeft + paddingRight, w),
        resolveSize(ceil(paint.fontMetrics.run { bottom - top }).toInt() + paddingTop + paddingBottom, h),
    )

    override fun onDraw(c: Canvas) {
        val left = paddingLeft.toFloat()
        val room = width - left - paddingRight
        val y = paddingTop - paint.fontMetrics.top
        if (room <= 0) return
        if (length <= room) {
            c.drawText(text, if (centered) left + (room - length) / 2 else left, y, paint)
            return
        }
        val now = SystemClock.uptimeMillis()
        if (since == 0L) since = now
        val lap = length + gap
        val time = (now - since) % (REST + (lap / speed).toLong())
        val moved = if (still) 0f else ((time - REST) * speed).coerceIn(0f, lap)
        val end = left + room
        val layer = c.saveLayer(left, 0f, end, height.toFloat(), null)
        c.drawText(text, left - moved, y, paint)
        c.drawText(text, left - moved + lap, y, paint)
        // Fade at the ends. The left one only shows while the text is moving, so that a resting name starts sharp.
        val soft = context.dp(20) / room
        val sharp = 1 - minOf(moved, lap - moved).div(context.dp(20)).coerceIn(0f, 1f)
        mask.shader = LinearGradient(left, 0f, end, 0f,
            intArrayOf(Color.argb((sharp * 255).toInt(), 0, 0, 0), Color.BLACK, Color.BLACK, Color.TRANSPARENT),
            floatArrayOf(0f, soft, 1 - soft, 1f), Shader.TileMode.CLAMP)
        c.drawRect(left, 0f, end, height.toFloat(), mask)
        c.restoreToCount(layer)
        if (still) return
        if (time < REST) postInvalidateDelayed(REST - time) else postInvalidateOnAnimation()
    }

    override fun onVisibilityAggregated(visible: Boolean) {
        super.onVisibilityAggregated(visible)
        if (visible) { since = 0L; invalidate() } // begin with the start of the name
    }

    private companion object { const val REST = 3000L }
}
