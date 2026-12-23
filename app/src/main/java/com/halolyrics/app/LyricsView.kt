package com.halolyrics.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.OverScroller
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** Seconds for the last song's lyrics, ring and cover to go, and for the next ones to come. */
const val FADE_OUT = .4f
const val FADE_IN = .7f

/**
 * Scrolling lyrics. They come up from the bottom, or with [Prefs.invert] down from the top. A band of light travels through each word as it is sung, then the line breaks up into particles at
 * a constant speed. Everything is a function of song time, so pausing freezes it and seeking back restores the words.
 *
 * Scrolling back runs the dissolve backwards for the lines that come into view, without touching the song. Tapping a line
 * jumps to it. Left alone for a few seconds, the old lines fade and the view returns to the current one.
 */
@SuppressLint("ViewConstructor")
class LyricsView(context: Context, private val scale: Float = 1f, private val interactive: Boolean = false) : View(context) {

    private class Particle(
        val x: Float, val y: Float, val jitter: Float, val life: Float, val vx: Float, val vy: Float,
        val phase: Float, val wobble: Float, val size: Float, val soft: Boolean, val color: Int,
    )

    private class Row(val line: Line, val fs: Float, val x: FloatArray, val y: FloatArray, val width: FloatArray, val height: Float) {
        var top = 0f
        var zoom = 1f
        var free = 0f // 1 when it may pass the limit
        /** How far scrolling has put a dissolved line back together, 0 to 1. */
        var restored = 0f
        val plan = SweepPlan(line.words, width, fs)
        val dust = arrayOfNulls<List<Particle>>(line.words.size)
    }

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, 800, false) }
    private val mask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val spark = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val dots = arrayOfNulls<Bitmap>(2)
    private val box = RectF()

    private var rows = emptyList<Row>()
    /** What this view shows: the lyrics it has laid out, [RING], or nothing yet. It fades out before the next comes in. */
    private var content: Any? = null
    private var presence = 1f
    private var waited = 0f
    private var lastTime = 0.0 // in the song, which is where lyrics that fade out stop
    private var builtFor: List<Any?> = emptyList()
    private var scroll = Float.NaN
    private var lastFrame = 0L
    private val onChange: () -> Unit = { invalidate() }

    private val ring = Ring(context, low = scale == 1f)

    /** How far down the middle of the ring is, or NaN for its usual place. */
    var ringAt by ring::at

    /** Where the lyrics stop next to the album art, in pixels from the top. The nearest line passes it by half a letter at most. */
    var floor = Float.NaN
        set(v) { if (v != field) { field = v; invalidate() } }
    /** No glow, dust or gliding: the current line is white, and the next one takes its place at once. */
    var still = false
        set(v) { if (v != field) { field = v; ring.still = v; invalidate() } }

    /** Lines fade out before they reach this, in pixels from the top. */
    var roof = 0f
        set(v) { if (v != field) { field = v; invalidate() } }
    private var em = 0f
    /** 1 when later lines are further down, -1 when they are further up. */
    private val way get() = if (Prefs.invert) -1 else 1
    /** The place of the current line: its edge next to the art, otherwise its middle. */
    private val base get() = if (floor.isNaN()) height / 2f else floor - way * em * .52f // a quarter em of that is above the letters
    /** The height of the text rows at the top of a wrapped line that are gone, so that what is left can close the gap. */
    private fun emptied(r: Row, t: Double): Float {
        if (!r.plan.active) return 0f
        val left = r.x.indices.firstOrNull { t < r.plan.at[it] + (r.width[it] + r.plan.soft) / r.plan.speed } ?: return 0f
        return r.y[left]
    }
    private fun spot(r: Row) = if (floor.isNaN()) r.top + r.height / 2 else r.top

    private var browsing = false
    private var leaving = 0f // 1 to 0 while the view glides back after browsing and old lines fade
    private var glide = 1f // seconds that takes
    private var glideFrom = 0f
    private val scroller = OverScroller(context)
    private val goBack = Runnable { stopBrowsing(1.4f) }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Playback.listen(onChange)
    }

    override fun onDetachedFromWindow() {
        Playback.unlisten(onChange)
        removeCallbacks(goBack)
        browsing = false
        leaving = 0f
        super.onDetachedFromWindow()
    }

    private fun build() {
        val key = listOf(content, width, Prefs.textSize, Prefs.theme, way)
        if (key == builtFor) return
        if (key[0] !== builtFor.getOrNull(0)) {
            scroll = Float.NaN
            browsing = false
            leaving = 0f
            removeCallbacks(goBack)
        }
        builtFor = key
        val size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, Prefs.textSize * scale, resources.displayMetrics)
        em = size
        var top = 0f
        rows = (content as? Lyrics)?.lines.orEmpty().map { l -> lay(l, size).also { it.top = top; top += it.height + size * .7f } }
        dots.indices.forEach { dots[it] = dot(color(it)) }
    }

    private fun color(i: Int) = if (i == 0) Prefs.theme.accent else Prefs.theme.glow

    /** Wrap one line's words to the view's width, shrinking the line if a single word is too wide. */
    private fun lay(line: Line, size: Float): Row {
        val pad = width * .08f
        val room = width - 2 * pad
        text.textSize = size
        val widest = line.words.maxOf { text.measureText(it.text.trimEnd()) }
        val fs = if (widest > room) size * room / widest else size
        text.textSize = fs
        val n = line.words.size
        val w = FloatArray(n) { text.measureText(line.words[it].text) }
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        var x = 0f
        var y = 0f
        var first = 0
        for (j in 0 until n) {
            if (j > first && x + text.measureText(line.words[j].text.trimEnd()) > room + 1) {
                first = j; x = 0f; y += fs * ROW
            }
            xs[j] = x; ys[j] = y; x += w[j]
        }
        for (j in 0 until n) xs[j] += pad
        return Row(line, fs, xs, ys, w, y + fs * ROW)
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0) return
        val nanos = System.nanoTime()
        val dt = if (lastFrame == 0L) 0f else ((nanos - lastFrame) / 1e9f).coerceAtMost(.1f)
        lastFrame = nanos
        val going = change(dt)
        if (!going) build() // what fades out stays as it was
        val lyrics = content as? Lyrics
        if (lyrics == null || rows.isEmpty()) return drawRing(canvas, dt, going)
        ring.reset()
        // Players can go back to the start a moment before they name the next song, so a jump waits to see if one follows.
        val now = Playback.position()
        waited = if (dt > 0 && !going && !Playback.jumped && abs(now - lastTime) > 1.5) waited + dt else 0f
        val unsure = waited > 0 && waited < .4f
        val t = if (going || unsure) lastTime else now
        lastTime = t

        val active = lyrics.indexAt(t)
        // Next to the art, a line stays until its last letter is gone. Then the next one comes at once, even if it is sung later.
        val before = rows.getOrNull(active - 1)
        val current = rows.getOrNull(active)
        val low = when {
            floor.isNaN() || still -> active
            before != null && before.plan.active && t < before.plan.gone -> active - 1
            current != null && current.plan.active && t >= current.plan.gone -> active + 1
            else -> active
        }.coerceIn(rows.indices)
        val target = spot(rows[low]) + if (floor.isNaN() || still || way < 0) 0f else emptied(rows[low], t)
        var moving = going || unsure || presence < 1
        if (browsing) {
            if (scroller.computeScrollOffset()) { scroll = scroller.currY.toFloat(); moving = true }
        } else {
            if (leaving > 0) { // glide back from where the finger left it, starting and ending gently
                leaving = max(0f, leaving - dt / glide)
                val q = 1 - leaving
                scroll = glideFrom + (target - glideFrom) * q * q * q * (q * (6 * q - 15) + 10)
            } else scroll = if (scroll.isNaN() || still) target else scroll + (target - scroll) * (1 - exp(-dt * 7))
            moving = leaving > 0 || abs(target - scroll) > .5f
        }
        val pulled = ((target - scroll) / (height * .12f)).coerceIn(0f, 1f)

        rows.forEachIndexed { i, r ->
            val zoom = if (i == active) 1.06f else 1f
            r.zoom = if (still) 1f else r.zoom + (zoom - r.zoom) * (1 - exp(-dt * 9))
            if (!still && abs(zoom - r.zoom) > .001f) moving = true
            val y = if (way > 0) base - scroll + r.top else base + scroll - r.top - r.height
            val from = if (!floor.isNaN()) base else height * if (way > 0) .06f else .94f
            // Tied to the finger: a line comes together on its way in from the edge, and apart on its way back.
            if (browsing) r.restored = pulled * (way * (y + r.height / 2 - from) / (height * .2f)).coerceIn(0f, 1f)
            else if (leaving == 0f) r.restored = 0f
            if (y + r.height < -r.fs || y > height + r.fs) return@forEachIndexed
            val middle = y + r.height / 2
            // A line that is being sung or breaking up gets to finish, wherever it is.
            val sung = !browsing && leaving == 0f && r.plan.active && i <= active && t < r.plan.end && (floor.isNaN() || i >= low || t >= r.plan.gone)
            r.free += ((if (sung) 1f else 0f) - r.free) * (if (still) 1f else 1 - exp(-dt * 9))
            val above = if (floor.isNaN()) 1f else (1 - (if (way > 0) base - y else y + r.height - base) / (r.fs * 1.2f)).coerceIn(0f, 1f)
            val fade = (min(middle - roof, height - middle) / (height * .22f)).coerceIn(0f, 1f) * (above + (1 - above) * r.free) * presence
            if (fade <= 0f) return@forEachIndexed
            canvas.save()
            canvas.translate(0f, y)
            canvas.scale(r.zoom, r.zoom, width * .08f, r.height / 2)
            drawRow(canvas, r, t, i, active, fade)
            canvas.restore()
        }
        if (still && !moving) {
            lastFrame = 0L
            val next = lyrics.lines.getOrNull(active + 1) // nothing changes before that
            if (Playback.playing && next != null) postInvalidateDelayed(((next.start - t) * 1000).toLong().coerceAtLeast(0) + 10)
        } else if (Playback.playing || moving) postInvalidateOnAnimation() else lastFrame = 0L
    }

    /** Moves on to what belongs here now. Returns whether something is still on its way out. */
    private fun change(dt: Float): Boolean {
        val next = when {
            Playback.lyrics != null -> Playback.lyrics
            Playback.song == null -> null
            // A ring from the last song stays until it is clear what comes next.
            Playback.settling && content !== RING -> null
            else -> RING
        }
        if (next !== content) {
            presence = if (still || content == null) 0f else presence - dt / FADE_OUT
            if (presence > 0) return true
            content = next
            lastTime = Playback.position()
            presence = 0f
            ring.reset()
        }
        // The ring draws itself in.
        presence = if (still || content === RING) 1f else (presence + dt / FADE_IN).coerceAtMost(1f)
        return false
    }

    private fun drawRing(canvas: Canvas, dt: Float, going: Boolean) {
        if (content !== RING) { ring.reset(); lastFrame = 0L; return }
        if (presence < 1) canvas.saveLayerAlpha(null, (presence * 255).toInt()) else canvas.save()
        // It stays in place when the clock goes, unlike the lyrics.
        val moving = ring.draw(canvas, width, height, dt)
        canvas.restore()
        if (moving || going) postInvalidateOnAnimation() else lastFrame = 0L
    }

    private fun drawRow(c: Canvas, r: Row, t: Double, index: Int, active: Int, fade: Float) {
        text.textSize = r.fs
        val fm = text.fontMetrics
        val baseline = (r.fs * ROW - (fm.descent - fm.ascent)) / 2 - fm.ascent
        if (still || t < r.line.start || !r.plan.active) {
            val a = if (index == active) 1f else if (still && index < active && r.plan.active && !browsing) 0f else if (index < active) .21f else .38f
            text.shader = null
            text.color = alpha(Color.WHITE, a * fade)
            r.line.words.forEachIndexed { j, w -> c.drawText(w.text, r.x[j], r.y[j] + baseline, text) }
            return
        }
        var time = t
        var alpha = fade
        if (r.restored > 0 && t > r.plan.begin) {
            val back = r.plan.end - r.restored * (r.plan.end - r.plan.begin)
            if (back < t) {
                time = back
                alpha *= (1 - .35f * r.restored) * if (browsing) 1f else leaving
            }
        }
        if (time >= r.plan.end || alpha <= 0f) return // dissolved
        for (j in r.line.words.indices) drawWord(c, r, j, t, time, baseline, alpha)
    }

    /** [t] drives the glow. [dissolveAt] drives the dissolve, and runs behind when scrolling has turned it back. */
    private fun drawWord(c: Canvas, r: Row, j: Int, t: Double, dissolveAt: Double, baseline: Float, fade: Float) {
        val word = r.line.words[j]
        val plan = r.plan
        val em = r.fs
        val x = r.x[j]
        val y = r.y[j] + baseline
        val w = r.width[j]
        val over = t - word.end
        val age = dissolveAt - plan.at[j]
        val front = (age * plan.speed).toFloat()
        val done = w + plan.soft
        // How far the light is through the word; past 1 it leaves on the far side.
        val h = if (over < 0) ((t - word.start) / max(.05, word.end - word.start)).coerceIn(0.0, 1.0).toFloat()
            else 1 + (over / SweepPlan.WAIT).coerceIn(0.0, 1.0).toFloat() * .6f

        if (front < done) {
            text.color = alpha(Color.WHITE, fade)
            text.shader = when {
                front >= 0 -> gradient(x + front - plan.soft, x + front, Color.TRANSPARENT, Color.WHITE)
                h < 1 -> gradient(x + h * w - em * .5f, x + h * w + em * .25f, Color.WHITE, DIM)
                else -> null
            }
            c.drawText(word.text, x, y, text)
            text.shader = null
        }
        if (t >= word.start && over < SweepPlan.WAIT) {
            // It is wide, so it swells and sinks at the ends of the word instead of jumping.
            val swell = min((t - word.start) / .09, 1 - max(0.0, over) / SweepPlan.WAIT).coerceIn(0.0, 1.0).toFloat()
            drawGlow(c, word.text, x, y, w, r.y[j], h, em, fade * swell)
        }
        if (front >= 0 && age < done / plan.speed + SweepPlan.LIFE + .1) drawDust(c, r, j, age, baseline, fade)
    }

    /** The glowing word, masked down to a broad, soft band around the light: brightest there and fading both ways. */
    private fun drawGlow(c: Canvas, s: String, x: Float, y: Float, w: Float, top: Float, h: Float, em: Float, fade: Float) {
        val at = x + h * w
        val behind = min(1.9f * em, w * .5f + .8f * em)
        val ahead = 1.1f * em
        val from = at - behind
        val to = at + ahead
        val room = 1.2f * em // for the glow outside the letters
        box.set(max(x - room, from), top - room, min(x + w + room, to), top + ROW * em + room)
        if (box.width() <= 0) return
        // Whole pixels, or the layer's half-covered edges escape the mask and show as thin lines.
        box.set(floor(box.left), floor(box.top), ceil(box.right), ceil(box.bottom))
        val layer = c.saveLayer(box, null)
        text.color = alpha(Prefs.theme.accent, fade)
        for ((radius, col) in arrayOf(1.2f to Prefs.theme.glow, .65f to Prefs.theme.accent, .2f to Prefs.theme.accent)) {
            text.setShadowLayer(radius * em, 0f, 0f, alpha(col, fade))
            c.drawText(s, x, y, text)
        }
        text.clearShadowLayer()
        val peak = behind / (behind + ahead)
        mask.shader = LinearGradient(from, 0f, to, 0f,
            intArrayOf(Color.TRANSPARENT, 0x38000000, 0xb8000000.toInt(), Color.BLACK, 0xa0000000.toInt(), 0x28000000, Color.TRANSPARENT),
            floatArrayOf(0f, peak * .3f, peak * .68f, peak, peak + (1 - peak) * .35f, peak + (1 - peak) * .72f, 1f), Shader.TileMode.CLAMP)
        c.drawPaint(mask)
        c.restoreToCount(layer)
    }

    private fun drawDust(c: Canvas, r: Row, j: Int, age: Double, baseline: Float, fade: Float) {
        val dust = r.dust[j] ?: makeDust(r.line.words[j].text, r.width[j], r.fs, baseline).also { r.dust[j] = it }
        for (p in dust) {
            val q = ((age - (p.x + r.plan.soft * .5f) / r.plan.speed - p.jitter) / (p.life * SweepPlan.LIFE)).toFloat()
            if (q <= 0 || q >= 1) continue
            val e = 1 - (1 - q) * (1 - q) // burst, then drift
            val x = r.x[j] + p.x + p.vx * e + sin(p.phase + q * 5) * p.wobble * q * 3
            val y = r.y[j] + p.y + p.vy * e + cos(p.phase + q * 4) * p.wobble * q * 2
            val z = p.size * (1 - q * .6f)
            spark.color = alpha(color(p.color), fade * min(1f, q * 12) * (1 - q).pow(1.3f))
            if (p.soft) {
                box.set(x - z * 3.5f, y - z * 3.5f, x + z * 3.5f, y + z * 3.5f)
                c.drawBitmap(dots[p.color]!!, null, box, spark)
            }
            c.drawRect(x - z / 2, y - z / 2, x + z / 2, y + z / 2, spark)
        }
    }

    /** Pick points inside the letter shapes, relative to the word's own box. */
    private fun makeDust(s: String, width: Float, fs: Float, baseline: Float): List<Particle> {
        val w = width.toInt()
        val h = (fs * ROW).toInt()
        if (w < 1 || h < 1) return emptyList()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        text.shader = null
        text.color = Color.WHITE
        Canvas(bmp).drawText(s, 0f, baseline, text)
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        bmp.recycle()
        val step = max(1.5f, fs / 15)
        val rnd = Random.Default
        val out = ArrayList<Particle>()
        var y = 0f
        while (y < h) {
            var x = 0f
            while (x < w) {
                if (px[y.toInt() * w + x.toInt()] ushr 24 >= 110) {
                    val dir = (rnd.nextFloat() - .5f) * 1.5f - way * .5f // mostly to the right, and away from the next lines
                    out += Particle(
                        x, y, (rnd.nextFloat() - .5f) * .1f, .55f + rnd.nextFloat() * .45f,
                        cos(dir) * fs * (.4f + rnd.nextFloat() * 1.3f), sin(dir) * fs * (.4f + rnd.nextFloat() * 1.3f),
                        rnd.nextFloat() * 2 * PI.toFloat(), fs * (.05f + rnd.nextFloat() * .16f),
                        step * (.55f + rnd.nextFloat() * .6f), rnd.nextFloat() < .22f, if (rnd.nextFloat() < .3f) 1 else 0,
                    )
                }
                x += step
            }
            y += step
        }
        return if (out.size > 1200) out.shuffled().take(1200) else out
    }

    private fun dot(color: Int): Bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).also {
        val p = Paint()
        p.shader = RadialGradient(16f, 16f, 16f, intArrayOf(color, alpha(color, .53f), alpha(color, 0f)),
            floatArrayOf(0f, .25f, 1f), Shader.TileMode.CLAMP)
        Canvas(it).drawRect(0f, 0f, 32f, 32f, p)
    }

    private fun gradient(x0: Float, x1: Float, a: Int, b: Int) = LinearGradient(x0, 0f, x1, 0f, a, b, Shader.TileMode.CLAMP)

    private fun alpha(color: Int, a: Float) = (color and 0xffffff) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

    private fun stopBrowsing(seconds: Float) {
        removeCallbacks(goBack)
        if (!browsing) return
        scroller.forceFinished(true)
        browsing = false
        leaving = if (still) 0f else 1f
        glide = seconds
        glideFrom = scroll
        invalidate()
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            scroller.forceFinished(true)
            return true
        }

        override fun onScroll(down: MotionEvent?, e: MotionEvent, dx: Float, dy: Float): Boolean {
            drag(dy)
            return true
        }

        override fun onFling(down: MotionEvent?, e: MotionEvent, vx: Float, vy: Float): Boolean {
            fling(vy)
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            tap(e.y)
            return true
        }
    })

    // Scrolling, also used by a screen that handles the touches itself.

    fun drag(dy: Float) {
        if (rows.isEmpty() || scroll.isNaN() || content !== Playback.lyrics) return
        removeCallbacks(goBack)
        scroller.forceFinished(true)
        browsing = true
        scroll = (scroll + way * dy).coerceIn(spot(rows.first()), spot(rows.last()))
        invalidate()
    }

    /** The finger is down: stay put. */
    fun hold() {
        removeCallbacks(goBack)
        scroller.forceFinished(true)
    }

    /** Takes the song to the line at [y], if there is one. */
    fun tap(y: Float): Boolean {
        if (Playback.lyrics?.synced != true || scroll.isNaN() || content !== Playback.lyrics) return false
        val at = scroll + way * (y - base)
        val row = rows.find { at >= it.top && at <= it.top + it.height } ?: return false
        if (Playback.position() >= row.plan.end && row.restored < .2f && row.plan.active) return false // nothing to see there
        stopBrowsing(.7f)
        Playback.seekTo(row.line.start + .01)
        return true
    }

    fun fling(vy: Float) {
        if (!browsing || still) return
        scroller.fling(0, scroll.toInt(), 0, -way * vy.toInt(), 0, 0, spot(rows.first()).toInt(), spot(rows.last()).toInt())
        invalidate()
    }

    /** The finger is up: go back to the current line after a while. */
    fun release() {
        removeCallbacks(goBack)
        if (browsing) postDelayed(goBack, RETURN_AFTER)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!interactive || rows.isEmpty() || scroll.isNaN()) return false
        gestures.onTouchEvent(e)
        removeCallbacks(goBack)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) release()
        return true
    }

    private companion object {
        const val RETURN_AFTER = 5_000L
        val RING = Any()
        const val ROW = 1.25f // line height, em
        val DIM = 0x73ffffff
    }
}
