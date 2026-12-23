package com.halolyrics.app

import android.graphics.Bitmap
import android.os.SystemClock
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The theme that takes its colours from the album cover. As the words come faster than usual for the song, the colours
 * get warmer and brighter and drift faster. As they slow down, they get cooler, darker and calmer.
 */
object Dynamic {
    private var source: Bitmap? = null
    private var made = THEMES.first { it.dynamic }
    private var changedAt = 0L

    /** For words, glow and particles, which keep their colours through a song. */
    val theme: Theme get() {
        val art = Playback.art
        if (art != null && art !== source) { // without a cover the last colours stay
            source = art
            made = Palette.of(pixels(art))
            changedAt = SystemClock.uptimeMillis()
        }
        return made
    }

    // What the background shows right now
    var a = made.a; private set
    var b = made.b; private set
    var base = made.base; private set
    /** Goes round and round, to move the lights by. */
    var phase = 0f; private set

    private val shown = arrayOf(floats(made.a), floats(made.b), floats(made.base))
    private var energy = .5f
    private var last = 0L

    /** Moves on to now. Returns whether there is more to come. */
    fun step(): Boolean {
        val t = theme
        val now = SystemClock.uptimeMillis()
        val dt = ((now - last) / 1000f).coerceIn(0f, .2f)
        last = now
        if (Playback.playing) {
            energy += (wanted() - energy) * (1 - exp(-dt * .9f))
            phase = (phase + dt * (.12f + .6f * energy)) % (200 * PI.toFloat())
        }
        // A new cover's colours flow in.
        listOf(t.a, t.b, t.base).forEachIndexed { i, to ->
            val target = floats(to)
            for (k in 0..2) shown[i][k] += (target[k] - shown[i][k]) * (1 - exp(-dt * 1.8f))
        }
        a = Palette.vary(color(shown[0]), energy, 7 * sin(phase * .7f))
        b = Palette.vary(color(shown[1]), energy, 7 * cos(phase * .5f))
        base = color(shown[2])
        return Playback.playing || now - changedAt < 4000
    }

    private fun wanted(): Float {
        val l = Playback.lyrics
        if (l != null && l.synced) return Pace.at(l, Playback.position())
        return if (Spectrum.real) (Spectrum.levels.average() * 1.6).toFloat().coerceIn(0f, 1f) else .4f
    }

    private fun floats(c: Int) = floatArrayOf((c shr 16 and 255).toFloat(), (c shr 8 and 255).toFloat(), (c and 255).toFloat())
    private fun color(f: FloatArray) = (255 shl 24) or (f[0].toInt() shl 16) or (f[1].toInt() shl 8) or f[2].toInt()

    private fun pixels(art: Bitmap): IntArray {
        val soft = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
        val small = Bitmap.createScaledBitmap(soft, 48, 48, true)
        return IntArray(48 * 48).also { small.getPixels(it, 0, 48, 0, 0, 48, 48) }
    }
}

/** How fast the words come, compared to the rest of the song. */
internal object Pace {
    private var of: Lyrics? = null
    private var starts = DoubleArray(0)
    private var usual = 1.0

    /** From 0, slow or silent, to 1, twice as fast as usual. The usual pace is a half. */
    fun at(l: Lyrics, t: Double): Float {
        if (l !== of) measure(l)
        val rate = starts.count { it > t - 2.5 && it < t + 2.5 } / 5.0
        if (rate == 0.0 || usual == 0.0) return 0f
        return (.5 + .5 * ln(rate / usual) / ln(2.0)).coerceIn(0.0, 1.0).toFloat()
    }

    private fun measure(l: Lyrics) {
        of = l
        val sung = l.lines.withIndex().filter { it.value.text.any(Char::isLetterOrDigit) }
        starts = sung.flatMap { it.value.words }.map { it.start }.toDoubleArray()
        // Breaks between verses don't count towards the usual pace.
        val time = sung.sumOf { (i, line) -> min(6.0, (l.lines.getOrNull(i + 1)?.start ?: (line.start + 4)) - line.start) }
        usual = if (time > 0) starts.size / time else 0.0
    }
}

internal object Palette {
    private const val BINS = 24

    /** Makes a theme of the two colours that stand out most in a picture. */
    fun of(pixels: IntArray): Theme {
        val weight = FloatArray(BINS)
        val sat = FloatArray(BINS)
        val value = FloatArray(BINS)
        for (p in pixels) {
            val (h, s, v) = hsv(p)
            if (s < .18f || v < .12f) continue
            val i = (h / 360 * BINS).toInt() % BINS
            val w = s * v
            weight[i] += w; sat[i] += s * w; value[i] += v * w
        }
        fun score(i: Int) = weight[i] + .5f * (weight[(i + 1) % BINS] + weight[(i + BINS - 1) % BINS])
        fun apart(i: Int, k: Int) = abs(i - k).let { min(it, BINS - it) }
        fun hue(i: Int) = (i + .5f) * 360 / BINS
        if (weight.sum() < pixels.size * .02f) // a black and white cover
            return theme(0xff4a4f5a.toInt(), 0xff2b2f3a.toInt(), 0xff08090c.toInt(), 0xffffffff.toInt(), 0xffb4bccb.toInt())
        val one = weight.indices.maxBy { score(it) }
        val two = weight.indices.filter { apart(it, one) >= 3 }.maxBy { score(it) }.takeIf { score(it) > .1f * score(one) }
        fun light(i: Int, h: Float): Int {
            val w = max(weight[i], 1e-6f)
            return calm(rgb(h, (sat[i] / w).coerceIn(.45f, .9f), (value[i] / w).coerceIn(.45f, .82f)))
        }
        val h1 = hue(one)
        val h2 = if (two != null) hue(two) else h1 + 35
        return theme(light(one, h1), light(two ?: one, h2), rgb(h1, .6f, .1f), rgb(h1, .16f, 1f), rgb(h2, .5f, 1f))
    }

    private fun theme(a: Int, b: Int, base: Int, accent: Int, glow: Int) = Theme("Dynamic", a, b, base, accent, glow, dynamic = true)

    /** Warmer and brighter as [energy] goes to 1, cooler and darker towards 0, with the hue off by [drift] degrees. */
    fun vary(c: Int, energy: Float, drift: Float): Int {
        val (h, s, v) = hsv(c)
        val way = (energy - .5f) * 2
        val target = if (way > 0) 25f else 225f
        val bright = v * (.82f + .36f * energy)
        if (s < .25f) return calm(rgb(target, s + .22f * abs(way), bright)) // a grey takes on the tint
        val off = ((target - h + 540) % 360) - 180 // the short way round
        val turn = off.coerceIn(-42f, 42f) * abs(way)
        return calm(rgb(h + turn + drift, s * (.94f + .12f * energy), bright))
    }

    /** Darkens a colour until white words stand out on it. */
    private fun calm(c: Int): Int {
        val light = (.2126f * (c shr 16 and 255) + .7152f * (c shr 8 and 255) + .0722f * (c and 255)) / 255
        if (light <= LIGHTEST) return c
        val (h, s, v) = hsv(c)
        return rgb(h, s, v * LIGHTEST / light)
    }

    const val LIGHTEST = .45f

    fun hsv(c: Int): FloatArray {
        val r = (c shr 16 and 255) / 255f
        val g = (c shr 8 and 255) / 255f
        val b = (c and 255) / 255f
        val top = maxOf(r, g, b)
        val d = top - minOf(r, g, b)
        val h = when {
            d == 0f -> 0f
            top == r -> 60 * ((g - b) / d)
            top == g -> 60 * ((b - r) / d + 2)
            else -> 60 * ((r - g) / d + 4)
        }
        return floatArrayOf((h + 360) % 360, if (top == 0f) 0f else d / top, top)
    }

    fun rgb(hue: Float, s: Float, v: Float): Int {
        val h = ((hue % 360) + 360) % 360 / 60
        fun part(n: Int): Int {
            val k = (n + h) % 6
            val x = v.coerceIn(0f, 1f) * (1 - s.coerceIn(0f, 1f) * max(0f, minOf(k, 4 - k, 1f)))
            return (x * 255 + .5f).toInt()
        }
        return (255 shl 24) or (part(5) shl 16) or (part(3) shl 8) or part(1)
    }
}
