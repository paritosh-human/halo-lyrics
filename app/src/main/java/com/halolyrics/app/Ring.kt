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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * For songs without lyrics: a circle that follows the music and throws off sparks on the beat. It is drawn as arcs
 * or as lines, whichever [Prefs.ringLines] says, in four colours. Each colour has its own range of
 * the sound, from bass to treble, and jumps on the beats in that range.
 * With [low] it sits where the lyrics would be, next to the album art.
 */
class Ring(private val context: Context, private val low: Boolean) {
    /** How far down its middle is, if not at the usual place. */
    var at = Float.NaN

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
    /** A particle shaken off an arc or a line, moving [dx], [dy] over its life. All live equally long, so a faster one gets farther. */
    private class Dust(val x: Float, val y: Float, val dx: Float, val dy: Float, val color: Int) { var age = 0f }
    private val dust = ArrayList<Dust>()
    /** For each arc or line: where it was, how hard it vibrates, and its share of the next particle. */
    private val was = FloatArray(ARCS)
    private val vibration = FloatArray(ARCS)
    private val due = FloatArray(ARCS)
    private var shed = 0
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
    private var kicks = 0
    private var spin = 0f
    private val waves = ArrayList<Float>() // how far each has gone, 0 to 1

    /** Only a plain circle. */
    var still = false

    fun reset() { shown = 0f; sparks.clear(); twinkles.clear(); waves.clear(); dust.clear(); vibration.fill(0f) }

    /** Returns whether anything is still moving. */
    fun draw(c: Canvas, w: Int, h: Int, dt: Float): Boolean {
        val middle = if (!at.isNaN()) at else if (low) h * (if (Prefs.invert) .3f else .64f) else h / 2f
        if (still) {
            val r = min(w * .18f, h * .17f)
            for ((width, a) in listOf(.13f to .12f, .06f to .2f, .02f to .9f)) {
                thin.strokeWidth = r * width
                thin.color = Prefs.theme.glow.faded(a)
                c.drawCircle(w / 2f, middle, r, thin)
            }
            return false
        }
        Spectrum.update(context, Playback.playing)
        shown = min(1f, shown + dt / .6f)
        val levels = Spectrum.levels
        val bass = (levels[0] + levels[1] + levels[2] + levels[3] + levels[4]) / 5
        averageBass += (bass - averageBass) * min(1f, dt * 1.5f)
        sinceBeat += dt
        val drive = Spectrum.drive
        // How much the low end is hitting right now.
        val thump = Spectrum.voices.pulse[0]
        if (Spectrum.real && Playback.playing && sinceBeat > .22f - .06f * drive && bass > averageBass * 1.12f + .03f) {
            sinceBeat = 0f
            repeat(18 + (26 * drive).toInt()) { addSpark(1 + .8f * drive) }
            if (drive > .35f) waves += 0f
        }

        // A hard song kicks the whole ring about: one way on one beat, another way on the next.
        val kick = drive * thump
        if (sinceBeat == 0f) kicks++
        val x = w / 2f + cos(kicks * 2.4f) * kick * w * .05f
        val y = middle + sin(kicks * 2.4f) * kick * w * .05f
        val size = if (low) min(w * .18f, h * .17f) else min(w, h) * .25f
        val r = size * (1 + .06f * bass + .24f * kick)
        val theme = Prefs.theme

        step = dt
        spin += dt * drive * drive * (.25f + 2.6f * bass * bass)
        if (theme !== colored) { colored = theme; colors = colorsOf(theme.glow) }
        // A few twinkles on the lines, only while there is sound.
        val twinkling = twinkles.iterator()
        while (twinkling.hasNext()) { val k = twinkling.next(); k.age += dt; if (k.age >= k.life) twinkling.remove() }
        if (Playback.playing && Spectrum.real && twinkles.size < 5 && Random.nextFloat() < dt * 9 * levels.average()) {
            twinkles += Twinkle(Random.nextInt(ARCS), Random.nextFloat(), .35f + Random.nextFloat() * .4f, .6f + Random.nextFloat() * .4f)
        }
        // Every hard beat sends a circle outwards.
        for (i in waves.indices) waves[i] += dt / .55f
        waves.removeAll { it >= 1 }
        for (q in waves) {
            thin.strokeWidth = size * .05f * (1 - q)
            thin.color = fade(theme.glow, shown * drive * .55f * (1 - q) * (1 - q))
            c.drawCircle(x, y, size * (1.1f + 1.25f * (1 - (1 - q) * (1 - q))), thin)
        }
        if (!Prefs.ringLines) drawArcs(c, x, y, r, size, drive)
        else for (k in CURVES - 1 downTo 0) {
            shape(k, x, y, r, drive)
            for (pass in 0..2) {
                line.strokeWidth = r * WIDTHS[pass]
                line.color = fade(colors[k], shown * ALPHAS[pass])
                c.drawPath(path, line)
            }
            for (t in twinkles) if (t.on % CURVES == k) {
                val i = (t.at * (px.size - 1)).toInt()
                drawTwinkle(c, t, px[i], py[i], r)
            }
        }

        val flying = dust.iterator()
        while (flying.hasNext()) {
            val p = flying.next()
            p.age += dt / DUST_LIFE
            if (p.age >= 1) { flying.remove(); continue }
            dot.color = fade(p.color, shown * .9f * (1 - p.age * p.age))
            c.drawCircle(p.x + p.dx * p.age, p.y + p.dy * p.age, size * .013f * (1 - .5f * p.age), dot)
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
        return Playback.playing || shown < 1 || sparks.isNotEmpty() || twinkles.isNotEmpty() || waves.isNotEmpty() || dust.isNotEmpty() || Spectrum.levels.any { it > .01f }
    }

    /**
     * Notes that string [i], an arc or a line, now stands [at] out from the circle, as a share of its radius, and calls
     * [place] with a number from 0 to 1 for each particle it shakes off: where along the string that one starts. How hard
     * the string vibrates sets how many there are and how fast they go.
     */
    private inline fun shake(i: Int, at: Float, place: (Float) -> Unit) {
        if (step > 0) vibration[i] = max(abs(at - was[i]) / step, vibration[i] * exp(-step * 5))
        was[i] = at
        if (!Playback.playing) return
        due[i] += step * 26 * force(i) * ARCS / if (Prefs.ringLines) CURVES else ARCS
        while (due[i] >= 1) {
            due[i]--
            if (dust.size < 260) place(++shed * .618034f % 1) // the golden ratio spreads them evenly
        }
    }

    /** From 0 for a string at rest towards 1 for one that vibrates hard. */
    private fun force(i: Int) = 1 - exp(-vibration[i] / 4)

    private fun addDust(i: Int, x: Float, y: Float, angle: Float, r: Float) {
        val far = r * (.12f + 1.7f * force(i))
        dust += Dust(x, y, cos(angle) * far, sin(angle) * far, colors[i % CURVES])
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

    private fun addSpark(force: Float) {
        val rnd = Random.Default
        sparks += Spark(rnd.nextFloat() * 2 * PI.toFloat(), (.5f + rnd.nextFloat() * .9f) * force, (rnd.nextFloat() - .5f) * .7f,
            .6f + rnd.nextFloat() * .7f, .008f + rnd.nextFloat() * .014f, rnd.nextFloat() < .6f)
    }

    /**
     * Overlapping arcs that stand on the circle, each a single closed line. Each colour is one range of the sound, and its three arcs, spread
     * around the circle, jump together on the beats in that range. Nothing moves without the sound.
     *
     * With [drive] the arcs grow, jump further, swing against each other and break up into the bands they are made of.
     */
    private fun drawArcs(c: Canvas, x: Float, y: Float, r: Float, size: Float, drive: Float) {
        val voices = Spectrum.voices
        val turn = 2 * PI.toFloat()
        val reach = turn / ARCS * 1.15f // half an arc's width, so each overlaps its neighbours
        for (i in 0 until ARCS) {
            val k = i % CURVES
            val m = Voices.SIZE
            val from = k * m
            val average = (from until from + m).sumOf { Spectrum.levels[it].toDouble() }.toFloat() / m
            // A third of the range leads each arc, so that the three aren't copies of one another.
            val own = (0 until m / 3).maxOf { Spectrum.levels[from + i / CURVES * (m / 3) + it] }
            val level = .7f * voices.level[k] + .3f * own
            val hit = voices.pulse[k]
            val middle = middle(i, drive)
            // In a hard song the three take turns: one shoots out at each beat, and the others less.
            val lead = if ((voices.beat[k] + k) % (ARCS / CURVES) == i / CURVES) 1.7f else .6f
            val punch = drive * (.3f * level + .7f * hit * (.5f + level) * lead)
            val tall = r * (.08f + .42f * level + .2f * hit + .85f * punch).coerceAtMost(1.4f)
            val path = arcs[i]
            path.rewind()
            for (s in 0..STEPS) {
                val q = 2f * s / STEPS - 1
                val hump = cos(q * PI.toFloat() / 2).let { it * it }
                // Its own bands, low to high along the arc, as spikes above and below the smooth shape.
                val at = (q + 1) / 2 * (m - 1)
                val j = at.toInt().coerceAtMost(m - 2)
                val band = Spectrum.levels[from + j] + (Spectrum.levels[from + j + 1] - Spectrum.levels[from + j]) * (at - j)
                val rough = drive * 2.4f * (band - average) + drive * hit * .4f * sin(q * 15 + i)
                val d = r + tall * hump * (1 + rough).coerceIn(.25f, 1.7f)
                val a = middle + q * reach
                if (s == 0) path.moveTo(x + cos(a) * d, y + sin(a) * d) else path.lineTo(x + cos(a) * d, y + sin(a) * d)
            }
            humps[i].set(path)
            box.set(x - r, y - r, x + r, y + r)
            path.arcTo(box, Math.toDegrees((middle + reach).toDouble()).toFloat(), -Math.toDegrees(2.0 * reach).toFloat())
            path.close()
            heights[i] = tall
            shake(i, tall / r) { along ->
                val q = (along - .5f) * 1.5f
                val a = middle + q * reach
                val d = r + tall * cos(q * PI.toFloat() / 2).let { it * it }
                addDust(i, x + cos(a) * d, y + sin(a) * d, a, r)
            }
            strength[i] = (.35f + .4f * level + .4f * hit).coerceAtMost(1f)
        }
        // A blurred copy of each arc, without its base so that the circle keeps its colours, lies under the lines.
        if (blurFor != size) {
            blurFor = size
            glow.maskFilter = BlurMaskFilter(size * .13f, BlurMaskFilter.Blur.NORMAL)
        }
        glow.strokeWidth = r * (.13f + .07f * drive)
        for (i in 0 until ARCS) {
            glow.color = fade(colors[i % CURVES], shown * strength[i] * .8f)
            c.drawPath(humps[i], glow)
        }
        for (i in 0 until ARCS) {
            thin.strokeWidth = r * (.024f + .014f * drive)
            thin.color = fade(colors[i % CURVES], shown * (.35f + .5f * strength[i]))
            c.drawPath(arcs[i], thin)
        }
        for (t in twinkles) {
            val q = (t.at - .5f) * 1.5f // not at the very ends, where arcs meet
            val d = r + heights[t.on] * cos(q * PI.toFloat() / 2).let { it * it }
            val a = middle(t.on, drive) + q * reach
            drawTwinkle(c, t, x + cos(a) * d, y + sin(a) * d, r)
        }
    }

    /** Where arc [i] stands. The ring turns as one, and with [drive] each colour also swings about its own place. */
    private fun middle(i: Int, drive: Float) =
        2 * PI.toFloat() * (.25f + (i + .5f) / ARCS) + spin + .24f * drive * sin(spin * TURNS[i % CURVES])

    /** Range [k] of the sound as a closed, smooth line. Its bands run up one side and back down the other. */
    private fun shape(k: Int, x: Float, y: Float, r: Float, drive: Float) {
        val m = Voices.SIZE
        fun level(i: Int): Float {
            val j = i % (2 * m)
            return Spectrum.levels[k * m + if (j < m) j else 2 * m - 1 - j]
        }
        val loud = Spectrum.voices.level[k] * .7f
        val hit = Spectrum.voices.pulse[k]
        // The waves travel only as fast as this range is loud, so they stop when the sound does.
        phase[k] += loud * step * FLOW[k] * (1 + 1.6f * drive)
        val n = px.size
        val turn = 2 * PI.toFloat()
        for (i in 0 until n) {
            val a = i * turn / n
            val at = i * 2f * m / n
            val q = at - at.toInt()
            val ease = q * q * (3 - 2 * q)
            val bulge = level(at.toInt()) * (1 - ease) + level(at.toInt() + 1) * ease
            val sharp = drive * hit * .14f * sin(a * (WAVES[k] * 3 + 1) - phase[k] * 2)
            val d = r * (1.02f + (.09f + .12f * drive) * hit + .22f * bulge * (1 + drive) + sin(a * WAVES[k] + phase[k]) * (.03f + .26f * loud * (1 + .7f * drive)) + sharp)
            val b = a + turn / 4
            px[i] = x + cos(b) * d
            py[i] = y + sin(b) * d
        }
        // A line vibrates with its range: by how loud that is and by its beats.
        shake(k, .4f * loud + (.2f + .3f * drive) * hit) { along ->
            val i = (along * n).toInt()
            addDust(k, px[i], py[i], i * turn / n + turn / 4, r)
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
        const val CURVES = Voices.COUNT // a colour for each range
        val TURNS = floatArrayOf(3f, 2.3f, -2.6f, -3.7f)
        const val ARCS = 12
        const val STEPS = 28
        const val DUST_LIFE = 1.1f // seconds
        val HUES = floatArrayOf(0f, 65f, -75f, 150f)
        val WAVES = intArrayOf(3, 5, 7, 11) // the higher the sound, the shorter its waves
        val FLOW = floatArrayOf(3f, -4f, 5f, -7f)
        val WIDTHS = floatArrayOf(.13f, .06f, .02f) // a soft glow around a thin bright line
        val ALPHAS = floatArrayOf(.1f, .22f, .95f)
    }

    private fun fade(color: Int, a: Float) = (color and 0xffffff) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)
}
