package com.halolyrics.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * An open lock at the left end. Touching it shows a dotted path to a closed one at the right end, and sliding it
 * about half the way locks. The closed lock slides back the same way. Touches anywhere else pass through.
 */
class SlideLock(context: Context) : View(context) {
    var onHeld: () -> Unit = {}
    /** It goes straight to where it belongs, without shaking or a wave through the dots. */
    var still = false
    var onChange: (Boolean) -> Unit = {}
    /** Called with how much of the path shows, from 0 to 1, so that what is in its way can fade. */
    var onPath: (Float) -> Unit = {}

    var locked = false
        set(v) { field = v; at = if (v) 1f else 0f; describe(); invalidate() }
    /** Fades the closed lock out. It still slides if touched. */
    var resting = false
        set(v) { if (v != field) { field = v; invalidate() } }
    private var seen = 1f

    /** How visible the open lock is. */
    var shown = 1f
        set(v) { if (v != field) { field = v; invalidate() } }

    private var at = 0f // where the lock is, 0 for left and open, 1 for right and closed
    private var path = 0f
    private var held = false
    private var grab = 0f
    private var nudged = 0f // seconds left of a little shake
    private var lastFrame = 0L
    private val inset = context.dp(36)
    private val s = context.dp(20)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = s * .13f; strokeCap = Paint.Cap.ROUND
    }
    private val shackle = Path()

    init { describe() }

    private fun describe() { contentDescription = if (locked) "Unlock taps" else "Lock taps" }

    /** Points to the lock, for someone who tries a control while locked. */
    fun nudge() { nudged = .5f; invalidate() }

    /** Puts the lock somewhere along its path, for the tutorial. Null lets go. */
    fun preview(to: Float?) {
        held = to != null
        if (to != null) at = to
        invalidate()
    }

    private fun flip() {
        locked = !locked
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        onChange(locked)
    }

    // Only screen readers click it. Touches slide it.
    override fun performClick(): Boolean { super.performClick(); if (isEnabled) flip(); return true }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val span = width - 2 * inset
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val home = if (locked) width - inset else inset
                if (!isEnabled || span <= 0 || abs(e.x - home) > context.dp(34) || (!locked && shown < .5f)) return false
                held = true
                grab = e.x - home
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onHeld()
            }
            MotionEvent.ACTION_MOVE -> at = ((e.x - grab - inset) / span).coerceIn(0f, 1f)
            MotionEvent.ACTION_UP -> { held = false; if ((if (locked) 1 - at else at) > ENOUGH) flip() }
            MotionEvent.ACTION_CANCEL -> held = false
        }
        invalidate()
        return true
    }

    override fun onDraw(c: Canvas) {
        val nanos = System.nanoTime()
        val dt = if (still) 10f else if (lastFrame == 0L) 0f else ((nanos - lastFrame) / 1e9f).coerceAtMost(.05f)
        lastFrame = nanos
        val home = if (locked) 1f else 0f
        if (!held) at += (home - at).coerceIn(-dt * 5, dt * 5)
        val before = path
        path = if (held) (path + dt * 6).coerceAtMost(1f) else (path - dt * 4).coerceAtLeast(0f)
        if (path != before) onPath(path)
        nudged = (nudged - dt).coerceAtLeast(0f)
        seen = if (resting) (seen - dt / 1.2f).coerceAtLeast(0f) else (seen + dt / .25f).coerceAtMost(1f)

        val y = height / 2f
        val span = width - 2 * inset
        if (path > 0) {
            val seconds = (nanos / 1_000_000 % 1_000_000) / 1000f
            for (i in 1..DOTS) {
                val p = i / (DOTS + 1f)
                val ahead = if (locked) at - p else p - at // dots the lock has passed are gone
                if (ahead < .06f) continue
                val order = if (locked) DOTS - i else i
                val wave = if (still) .5f else .5f + .5f * sin(seconds * 7 - order * .9f)
                fill.color = Color.WHITE.faded(path * (.3f + .6f * wave))
                c.drawCircle(inset + span * p, y, context.dp(3) * (.8f + .4f * wave), fill)
            }
            if (abs(1 - home - at) > .1f) drawLock(c, inset + span * (1 - home), y, home, path * .4f)
        }
        val shake = sin(nudged * 40) * context.dp(5) * nudged * 2
        drawLock(c, inset + span * at + shake, y, 1 - at, maxOf(path, .8f * if (locked) seen else shown))
        if (held || path > 0 || at != home || nudged > 0 || seen != (if (resting) 0f else 1f)) postInvalidateOnAnimation() else lastFrame = 0L
    }

    /** [open] runs from 0, closed, to 1. */
    private fun drawLock(c: Canvas, x: Float, y: Float, open: Float, alpha: Float) {
        if (alpha <= 0) return
        fill.color = Color.WHITE.faded(alpha)
        stroke.color = fill.color
        val top = y - s * .05f
        c.drawRoundRect(x - s * .4f, top, x + s * .4f, top + s * .58f, s * .13f, s * .13f, fill)
        val r = s * .24f
        val arch = top - s * .2f - s * .14f * open
        shackle.rewind()
        shackle.moveTo(x - r, top)
        shackle.lineTo(x - r, arch)
        shackle.arcTo(x - r, arch - r, x + r, arch + r, 180f, 180f, false)
        shackle.lineTo(x + r, arch + s * .2f * (1 - open) + s * .06f * open)
        c.drawPath(shackle, stroke)
    }

    private companion object {
        const val DOTS = 6
        const val ENOUGH = .45f // about half the way, then it goes on by itself
    }
}

/** This colour at [a] of full strength. */
fun Int.faded(a: Float) = (this and 0xffffff) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)
