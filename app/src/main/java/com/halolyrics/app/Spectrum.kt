package com.halolyrics.app

import android.content.Context
import android.os.SystemClock
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * How strongly each band of the music shakes the phone, from 0 to 1, low to high, for the ring. See [Tremor].
 *
 * With headphones, or when the speaker is too quiet to feel, [levels] is one slow breath, the same for every band.
 */
object Spectrum {
    const val BANDS = 36
    val levels = FloatArray(BANDS)
    /** Whether [levels] comes from the music. */
    var real = false; private set

    private val target = FloatArray(BANDS)
    val voices = Voices(levels)
    /** How hard the song hits, from 0 for a calm one to 1. */
    val drive get() = if (real) intensity.value else 0f
    private val intensity = Intensity()
    private var lastUpdate = 0L

    /** Call once per frame while drawing. */
    fun update(c: Context, playing: Boolean) {
        val nanos = System.nanoTime()
        val dt = ((nanos - lastUpdate) / 1e9f).coerceIn(0f, .1f)
        if (nanos - lastUpdate > 500_000_000L) voices.clear()
        lastUpdate = nanos
        val now = SystemClock.uptimeMillis()
        val felt = if (playing) Shake.read(c, now) else null
        real = felt != null
        when {
            !playing -> target.fill(0f)
            felt == null -> breathe(now / 1000.0)
            else -> { felt.copyInto(target); intensity.step(felt, dt) }
        }
        for (i in levels.indices) {
            val rate = if (target[i] > levels[i]) 28f else 7f + 11f * drive // jump up, sink slowly
            levels[i] += (target[i] - levels[i]) * (1 - exp(-dt * rate))
        }
        voices.step(dt, real && playing)
    }

    /** Without the real rhythm, one calm breath for every band alike, rather than a made-up song. */
    private fun breathe(t: Double) = target.fill((.2 + .08 * sin(t * 1.5)).toFloat())
}

/**
 * Tells hard songs from calm ones by how full the sound is and how much of it keeps hitting anew. Neither depends on the
 * volume. It takes a second or two to make up its mind, so that one loud note doesn't change the picture.
 */
class Intensity {
    var value = 0f; private set
    private var before = FloatArray(0)
    private var full = 0f
    private var hits = 0f

    fun step(levels: FloatArray, dt: Float) {
        if (before.size != levels.size || dt > .5f) { before = levels.copyOf(); return } // the first sound after a break
        var up = 0f
        for (i in levels.indices) up += (levels[i] - before[i]).coerceAtLeast(0f)
        levels.copyInto(before)
        val k = 1 - exp(-dt / 1.2f)
        hits += (up / levels.size / dt - hits) * k
        full += (levels.average().toFloat() - full) * k
        val now = .5f * ((full - FULL_FROM) / FULL_RANGE).coerceIn(0f, 1f) + .5f * ((hits - HITS_FROM) / HITS_RANGE).coerceIn(0f, 1f)
        value += (now - value) * (1 - exp(-dt / if (now > value) .6f else 2f))
    }

    private companion object {
        const val FULL_FROM = .5f
        const val FULL_RANGE = .15f
        const val HITS_FROM = 1.4f
        const val HITS_RANGE = 1.1f
    }
}

/**
 * Splits the bands into [COUNT] neighbouring ranges, from bass to treble, and finds the beats in each by itself. So the
 * kick, the melody and the hi-hats each move their own part of a picture.
 */
class Voices(private val levels: FloatArray) {
    /** How loud each range is, 0 to 1. A range that stays quiet through the song is lifted, so that it shows too. */
    val level = FloatArray(COUNT)
    /** Jumps up at every beat in the range and sinks until the next. */
    val pulse = FloatArray(COUNT)
    /** How many beats each range has had. */
    val beat = IntArray(COUNT)
    private val average = FloatArray(COUNT)
    private val peak = FloatArray(COUNT)
    private val before = FloatArray(COUNT)
    private val since = FloatArray(COUNT)

    fun clear() = listOf(level, pulse, average, peak, before, since).forEach { it.fill(0f) }

    /** [beats] is false when the levels aren't from real sound. */
    fun step(dt: Float, beats: Boolean) {
        for (k in 0 until COUNT) {
            var top = 0f
            var sum = 0f
            for (i in k * SIZE until (k + 1) * SIZE) { top = max(top, levels[i]); sum += levels[i] }
            val now = (top + sum / SIZE) / 2
            peak[k] = max(now, peak[k] + (now - peak[k]) * (1 - exp(-dt / 5f)))
            level[k] = (now * if (beats) (.85f / max(peak[k], .01f)).coerceIn(1f, 1.7f) else 1f).coerceAtMost(1f)
            pulse[k] *= exp(-dt * 6f)
            since[k] += dt
            val rise = now - average[k]
            if (beats && now > before[k] && rise > .04f + .1f * average[k] && since[k] > .12f) {
                since[k] = 0f
                beat[k]++
                pulse[k] = max(pulse[k], (rise * 5).coerceIn(.4f, 1f))
            }
            average[k] += rise * (1 - exp(-dt / .3f))
            before[k] = now
        }
    }

    companion object {
        const val COUNT = 4
        const val SIZE = Spectrum.BANDS / COUNT
    }
}
