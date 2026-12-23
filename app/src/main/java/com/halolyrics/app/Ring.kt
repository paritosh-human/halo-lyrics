package com.halolyrics.app

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * For songs without lyrics: a circle that follows the music and throws off sparks on the beat. It is drawn as arcs
 * or as lines, whichever [Prefs.ringLines] says, in four colours: the live sound, its ghost a second behind, the slow
 * swells and the sudden hits.
 * With [low] it sits where the lyrics would be, under the album art.
 */
class Ring(private val context: Context, private val low: Boolean) {
    private class Spark(val angle: Float, val speed: Float, val turn: Float, val life: Float, val size: Float, val bright: Boolean) {
        var age = 0f
    }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    /** Without the adding up of [line], so that arcs don't turn white where they overlap. */
    private val thin = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val box = RectF()
    private val arcs = Array(ARCS) { Path() }
    private val humps = Array(ARCS) { Path() }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    }
    private var blurFor = 0f
    private val strength = FloatArray(ARCS)
    private val heights = FloatArray(ARCS)
    private class Twinkle(val on: Int, val at: Float, val life: Float, val size: Float) { var age = 0f }
    private val twinkles = ArrayList<Twinkle>()
    private val sparks = ArrayList<Spark>()
    private val path = Path()
    private val px = FloatArray(72)
    private val py = FloatArray(px.size)
    private var colored: Theme? = null
    private var colors = IntArray(CURVES)
    private val phase = FloatArray(CURVES)
    private var step = 0f
    private var shown = 0f
    private var averageBass = 0f
    private var sinceBeat = 0f

    fun reset() { shown = 0f; sparks.clear(); twinkles.clear() }

    /** Returns whether anything is still moving. */
    fun draw(c: Canvas, w: Int, h: Int, dt: Float): Boolean {
        Spectrum.update(context, Playback.playing)
        shown = min(1f, shown + dt / .6f)
        val levels = Spectrum.levels
        val bass = (levels[0] + levels[1] + levels[2] + levels[3] + levels[4]) / 5
        averageBass += (bass - averageBass) * min(1f, dt * 1.5f)
        sinceBeat += dt
        if (Spectrum.real && Playback.playing && sinceBeat > .22f && bass > averageBass * 1.12f + .03f) {
            sinceBeat = 0f
            repeat(18) { addSpark() }
        }

        val x = w / 2f
        val y = if (low) h * .64f else h / 2f
        val size = if (low) min(w * .18f, h * .17f) else min(w, h) * .25f
        val r = size * (1 + .06f * bass)
        val theme = Prefs.theme

        step = dt
        if (theme !== colored) { colored = theme; colors = colorsOf(theme.glow) }
        // A few twinkles on the lines, only while there is sound.
        val twinkling = twinkles.iterator()
        while (twinkling.hasNext()) { val k = twinkling.next(); k.age += dt; if (k.age >= k.life) twinkling.remove() }
        if (Playback.playing && Spectrum.real && twinkles.size < 5 && Random.nextFloat() < dt * 9 * levels.average()) {
            twinkles += Twinkle(Random.nextInt(ARCS), Random.nextFloat(), .35f + Random.nextFloat() * .4f, .6f + Random.nextFloat() * .4f)
        }
        if (!Prefs.ringLines) drawArcs(c, x, y, r, size)
        else for (k in CURVES - 1 downTo 0) {
            shape(k, x, y, r)
            for (pass in 0..2) {
                line.strokeWidth = r * WIDTHS[pass]
                line.color = fade(colors[k], shown * ALPHAS[pass] * if (k == GHOST) .5f else 1f)
                c.drawPath(path, line)
            }
            for (t in twinkles) if (t.on % CURVES == k) {
                val i = (t.at * (px.size - 1)).toInt()
                drawTwinkle(c, t, px[i], py[i], r)
            }
        }

        val all = sparks.iterator()
        while (all.hasNext()) {
            val s = all.next()
            s.age += dt
            val q = s.age / s.life
            if (q >= 1) { all.remove(); continue }
            val e = 1 - (1 - q) * (1 - q)
            val d = r * (1.15f + s.speed * e)
            val a = s.angle + s.turn * q
            val z = r * s.size * (1 - q * .6f)
            val color = if (s.bright) theme.accent else colors[(s.life * 100).toInt() % CURVES]
            val sx = x + cos(a) * d
            val sy = y + sin(a) * d
            dot.color = fade(color, shown * (1 - q) * .25f)
            c.drawCircle(sx, sy, z * 2.6f, dot)
            dot.color = fade(color, shown * (1 - q))
            c.drawCircle(sx, sy, z, dot)
        }
        return Playback.playing || shown < 1 || sparks.isNotEmpty() || twinkles.isNotEmpty() || Spectrum.versions.all.any { v -> v.any { it > .01f } }
    }

    /** A tiny four-pointed star that swells and fades. */
    private fun drawTwinkle(c: Canvas, t: Twinkle, x: Float, y: Float, r: Float) {
        val shine = sin(t.age / t.life * PI.toFloat()).coerceAtLeast(0f)
        val z = r * .075f * t.size * shine
        dot.color = fade(Prefs.theme.accent, shown * shine * .85f)
        c.drawCircle(x, y, r * .016f * t.size, dot)
        path.rewind()
        val w = z * .13f
        path.moveTo(x, y - z); path.lineTo(x + w, y - w); path.lineTo(x + z, y); path.lineTo(x + w, y + w)
        path.lineTo(x, y + z); path.lineTo(x - w, y + w); path.lineTo(x - z, y); path.lineTo(x - w, y - w)
        path.close()
        c.drawPath(path, dot)
    }

    private fun addSpark() {
        val rnd = Random.Default
        sparks += Spark(rnd.nextFloat() * 2 * PI.toFloat(), .5f + rnd.nextFloat() * .9f, (rnd.nextFloat() - .5f) * .7f,
            .6f + rnd.nextFloat() * .7f, .008f + rnd.nextFloat() * .014f, rnd.nextFloat() < .6f)
    }

    /**
     * Overlapping arcs that stand on the circle, each a single closed line. Each colour is one version of the sound, and has an arc for the
     * bass, one for the middle and one for the treble. Nothing moves without the sound.
     */
    private fun drawArcs(c: Canvas, x: Float, y: Float, r: Float, size: Float) {
        val versions = Spectrum.versions.all
        val turn = 2 * PI.toFloat()
        val reach = turn / ARCS * 1.15f // half an arc's width, so each overlaps its neighbours
        for (i in 0 until ARCS) {
            val version = versions[i % CURVES]
            val m = version.size / (ARCS / CURVES)
            val from = i / CURVES * m
            var top = 0f
            var sum = 0f
            for (j in from until from + m) { top = max(top, version[j]); sum += version[j] }
            val level = (top + sum / m) / 2
            val middle = turn / 4 + (i + .5f) * turn / ARCS
            val tall = r * (.1f + .55f * level)
            val dim = if (i % CURVES == GHOST) .65f else 1f
            val path = arcs[i]
            path.rewind()
            for (s in 0..STEPS) {
                val q = 2f * s / STEPS - 1
                val hump = cos(q * PI.toFloat() / 2).let { it * it }
                val d = r + tall * hump
                val a = middle + q * reach
                if (s == 0) path.moveTo(x + cos(a) * d, y + sin(a) * d) else path.lineTo(x + cos(a) * d, y + sin(a) * d)
            }
            humps[i].set(path)
            box.set(x - r, y - r, x + r, y + r)
            path.arcTo(box, Math.toDegrees((middle + reach).toDouble()).toFloat(), -Math.toDegrees(2.0 * reach).toFloat())
            path.close()
            heights[i] = tall
            strength[i] = dim * (.4f + .6f * level)
        }
        // A blurred copy of each arc, without its base so that the circle keeps its colours, lies under the lines.
        if (blurFor != size) {
            blurFor = size
            glow.maskFilter = BlurMaskFilter(size * .13f, BlurMaskFilter.Blur.NORMAL)
        }
        glow.strokeWidth = r * .13f
        for (i in 0 until ARCS) {
            glow.color = fade(colors[i % CURVES], shown * strength[i] * .8f)
            c.drawPath(humps[i], glow)
        }
        for (i in 0 until ARCS) {
            thin.strokeWidth = r * .024f
            thin.color = fade(colors[i % CURVES], shown * (.35f + .5f * strength[i]))
            c.drawPath(arcs[i], thin)
        }
        for (t in twinkles) {
            val q = (t.at - .5f) * 1.5f // not at the very ends, where arcs meet
            val d = r + heights[t.on] * cos(q * PI.toFloat() / 2).let { it * it }
            val a = turn / 4 + (t.on + .5f) * turn / ARCS + q * reach
            drawTwinkle(c, t, x + cos(a) * d, y + sin(a) * d, r)
        }
    }

    /** Version [k] of the sound as a closed, smooth line. Its bands run up one side and back down the other. */
    private fun shape(k: Int, x: Float, y: Float, r: Float) {
        val version = Spectrum.versions.all[k]
        // Neighbouring bands in groups of three, for a calmer line.
        val m = version.size / 3
        fun level(i: Int): Float {
            val j = i % (2 * m)
            val b = 3 * if (j < m) j else 2 * m - 1 - j
            return (version[b] + version[b + 1] + version[b + 2]) / 3
        }
        var loud = 0f
        for (i in 0 until m) loud += level(i) / m
        // The waves travel only as fast as this version is loud, so they stop when the sound does.
        // The ghost follows in the live line's track, always a little behind it.
        if (k == GHOST) phase[k] = phase[0] - 1.3f else phase[k] += loud * step * FLOW[k]
        val n = px.size
        val turn = 2 * PI.toFloat()
        for (i in 0 until n) {
            val a = i * turn / n
            val at = i * 2f * m / n
            val q = at - at.toInt()
            val ease = q * q * (3 - 2 * q)
            val bulge = level(at.toInt()) * (1 - ease) + level(at.toInt() + 1) * ease
            val d = r * (1.02f + .3f * bulge + sin(a * WAVES[k] + phase[k]) * (.03f + .26f * loud))
            val b = a + turn / 4
            px[i] = x + cos(b) * d
            py[i] = y + sin(b) * d
        }
        path.rewind()
        path.moveTo((px[n - 1] + px[0]) / 2, (py[n - 1] + py[0]) / 2)
        for (i in 0 until n) {
            val j = (i + 1) % n
            path.quadTo(px[i], py[i], (px[i] + px[j]) / 2, (py[i] + py[j]) / 2)
        }
        path.close()
    }

    /** The theme's own glow colour and three others around it on the colour wheel. */
    private fun colorsOf(glow: Int): IntArray {
        val hsv = FloatArray(3)
        Color.colorToHSV(glow, hsv)
        return IntArray(CURVES) { Color.HSVToColor(floatArrayOf((hsv[0] + HUES[it] + 360) % 360, hsv[1].coerceIn(.55f, .8f), 1f)) }
    }

    private companion object {
        const val CURVES = 4 // one for each of the versions
        const val GHOST = 1
        const val ARCS = 12
        const val STEPS = 28
        val HUES = floatArrayOf(0f, 65f, -75f, 150f)
        val WAVES = intArrayOf(5, 5, 3, 7)
        val FLOW = floatArrayOf(4f, 4f, -3f, -7f)
        val WIDTHS = floatArrayOf(.13f, .06f, .02f) // a soft glow around a thin bright line
        val ALPHAS = floatArrayOf(.1f, .22f, .95f)
    }

    private fun fade(color: Int, a: Float) = (color and 0xffffff) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)
}
