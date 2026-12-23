package com.halolyrics.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The current theme: two soft lights over a dark base colour, or one solid colour. */
class HaloBackground(private val corner: Float = 0f, private val alpha: Int = 255, private val showArt: Boolean = false) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val artPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private class Cover(val art: Bitmap?, val ghost: Bitmap?, val song: Song?) { var seen = 0f }
    /** The last one is there to stay, the ones before it are on their way out. */
    private val covers = ArrayList<Cover>()
    private var lastFrame = 0L
    /** Without the changes of the dynamic background, or fading between covers. */
    var still = false
        set(v) { if (v != field) { field = v; invalidateSelf() } }
    /** From 0 to 1, how far the album art has moved away to make room for the lyrics. */
    var lift = 0f
        set(v) { if (v != field) { field = v; invalidateSelf() } }

    private fun artSize(w: Int, h: Int) = min(w * .98f, h * .55f)
    private fun artMiddle(h: Int, lift: Float) = h * if (Prefs.invert) .69f + .04f * lift else .3f - .06f * lift
    /** A place near the edge of the album art that faces the lyrics. [out] is .5 at the very edge and 0 in the middle. */
    private fun artSide(w: Int, h: Int, lift: Float, out: Float) = artMiddle(h, lift) + artSize(w, h) * if (Prefs.invert) -out else out
    /** Where the album art starts to fade towards the lyrics, once it has made room, on a background of this size. */
    fun artFade(w: Int, h: Int) = artSide(w, h, 1f, .5f - EDGE)
    /** Where the album art ends for the eye right now, on a background of this size. */
    fun artEdge(w: Int, h: Int) = artSide(w, h, lift, .5f - EDGE / 4)

    /** The middle of the album art before it makes room, on a background of this height. */
    fun artCentre(h: Int) = artMiddle(h, 0f)

    /** Album art beside the current line: washed out, faint, and melting into the background at its edges. */
    private fun drawArt(c: Canvas) {
        val art = Playback.art
        if (covers.isEmpty() || covers.last().art !== art) covers += Cover(art, art?.let(::ghostOf), Playback.song)
        val cover = covers.last()
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1000f).coerceAtMost(.1f)
        for (old in covers) if (old !== cover) old.seen -= dt / FADE_OUT
        covers.removeAll { it !== cover && (still || it.seen <= 0 || it.ghost == null) }
        // The last song's cover goes first. A better copy of the same song's cover just blends in.
        if (still) cover.seen = 1f
        else if (covers.none { it.song != cover.song }) cover.seen = (cover.seen + dt / FADE_IN).coerceAtMost(1f)
        val size = artSize(bounds.width(), bounds.height())
        val x = bounds.exactCenterX()
        val y = bounds.top + artMiddle(bounds.height(), lift)
        val box = RectF(x - size / 2, y - size / 2, x + size / 2, y + size / 2)
        fun paint(b: Bitmap?, a: Float) {
            if (b == null || a <= 0) return
            artPaint.alpha = (a * ART * 255).toInt()
            c.drawBitmap(b, null, box, artPaint)
        }
        covers.forEach { paint(it.ghost, it.seen) }
        if (cover.seen < 1) { lastFrame = now; invalidateSelf() } else lastFrame = 0L
    }

    private fun ghostOf(art: Bitmap): Bitmap {
        val n = 480
        val out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val side = min(art.width, art.height)
        val from = Rect((art.width - side) / 2, (art.height - side) / 2, (art.width + side) / 2, (art.height + side) / 2)
        val soft = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
        c.drawBitmap(soft, from, Rect(0, 0, n, n), Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(.45f) })
        })
        // Fade the four sides, one direction at a time, which keeps the picture square.
        val clear = intArrayOf(Color.TRANSPARENT, 0x28000000, 0x80000000.toInt(), 0xd8000000.toInt(), Color.BLACK,
            Color.BLACK, 0xd8000000.toInt(), 0x80000000.toInt(), 0x28000000, Color.TRANSPARENT)
        val at = FloatArray(10) { if (it < 5) it / 4f * EDGE else 1 - (9 - it) / 4f * EDGE }
        for ((x, y) in listOf(n.toFloat() to 0f, 0f to n.toFloat())) c.drawPaint(Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = LinearGradient(0f, 0f, x, y, clear, at, Shader.TileMode.CLAMP)
        })
        return out
    }

    private val again = Runnable { invalidateSelf() }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val t = Prefs.theme
        val r = max(b.width(), b.height()).toFloat()
        val live = t.dynamic && !still
        val more = live && Dynamic.step()
        fun fill(shader: Shader?) {
            paint.shader = shader
            canvas.drawRoundRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), corner, corner, paint)
        }
        fun light(x: Float, y: Float, color: Int) =
            fill(RadialGradient(b.left + b.width() * x, b.top + b.height() * y, r * .6f, color, color and 0xffffff, Shader.TileMode.CLAMP))
        paint.color = if (live) Dynamic.base else t.base
        paint.alpha = alpha
        fill(null)
        if (live) {
            val p = Dynamic.phase
            light(.88f - .14f * sin(p * .8f), .88f - .12f * cos(p * .6f), Dynamic.b)
            light(.22f + .14f * sin(p), .12f + .1f * cos(p * .7f), Dynamic.a)
        } else if (!t.solid) {
            light(.9f, .9f, t.b)
            light(.2f, .1f, t.a)
        }
        if (showArt) drawArt(canvas)
        if (more) { unscheduleSelf(again); scheduleSelf(again, SystemClock.uptimeMillis() + 33) }
    }

    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, corner)
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val ART = .38f
        const val EDGE = .2f // how much of the picture each side takes to fade
    }
}
