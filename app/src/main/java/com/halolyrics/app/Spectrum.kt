package com.halolyrics.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * How loud each band of frequencies is in the sound the phone is playing, from 0 to 1, low to high.
 *
 * Android guards this with the microphone permission, though nothing is recorded or kept. Without the permission, or when
 * the system gives only silence, [levels] is one slow breath, the same for every band.
 */
object Spectrum {
    const val BANDS = 36
    val levels = FloatArray(BANDS)
    /** True while [levels] comes from the real sound. */
    var real = false; private set

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var visualizer: Visualizer? = null
    private var bytes = ByteArray(0)
    private val target = FloatArray(BANDS)
    val versions = Versions(levels)
    private var lastUpdate = 0L
    private var lastRead = 0L
    private var lastSound = 0L
    private var failedAt = -60_000L
    private val release = Runnable { close() }

    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Call once per frame while drawing. It stops listening by itself when the calls stop. */
    fun update(c: Context, playing: Boolean) {
        val nanos = System.nanoTime()
        val dt = ((nanos - lastUpdate) / 1e9f).coerceIn(0f, .1f)
        if (nanos - lastUpdate > 500_000_000L) versions.clear()
        lastUpdate = nanos
        main.removeCallbacks(release)
        main.postDelayed(release, 1000)
        val now = SystemClock.uptimeMillis()
        if (!playing) target.fill(0f)
        else {
            if (visualizer == null && allowed(c) && now - failedAt > 5000) open(now)
            if (now - lastRead >= 25) {
                lastRead = now
                val v = visualizer
                if (v != null && runCatching { v.getFft(bytes) }.getOrNull() == Visualizer.SUCCESS && bytes.any { it.toInt() != 0 }) {
                    bands(bytes, v.samplingRate / 1000, target, Prefs.ringHeight / 2f)
                    lastSound = now
                }
            }
            real = now - lastSound < 2000
            if (!real) breathe(now / 1000.0)
        }
        for (i in levels.indices) {
            val rate = if (target[i] > levels[i]) 28f else 7f // jump up, sink slowly
            levels[i] += (target[i] - levels[i]) * (1 - exp(-dt * rate))
        }
        versions.step(nanos / 1_000_000, dt)
    }

    private fun open(now: Long) {
        runCatching {
            visualizer = Visualizer(0).apply {
                enabled = false
                captureSize = 1024.coerceIn(Visualizer.getCaptureSizeRange()[0], Visualizer.getCaptureSizeRange()[1])
                scalingMode = Visualizer.SCALING_MODE_NORMALIZED // independent of the volume
                bytes = ByteArray(captureSize)
                enabled = true
            }
        }.onFailure { Log.w("Halo", "Can't read the sound", it); failedAt = now; close() }
    }

    private fun close() {
        runCatching { visualizer?.release() }
        visualizer = null
    }

    /** Without the real sound, one calm breath for every band alike, rather than a made-up song. */
    private fun breathe(t: Double) = target.fill((.2 + .08 * sin(t * 1.5)).toFloat())

    /**
     * Turns the visualiser's packed FFT (real and imaginary bytes per bin) into loudness for bands spaced evenly by ear,
     * from 45 Hz to 14 kHz. [linear] is how much of each level follows the plain strength of the sound, where loud parts
     * stand out, and the rest follows decibels, where quiet parts show too. Both reach 1 at the same loudness.
     */
    internal fun bands(fft: ByteArray, sampleRate: Int, out: FloatArray, linear: Float = 0f) {
        val bins = fft.size / 2
        val width = sampleRate / fft.size.toDouble()
        fun edge(i: Int) = LOW * (HIGH / LOW).pow(i / out.size.toDouble()) / width
        for (i in out.indices) {
            val from = edge(i).toInt().coerceIn(1, bins - 1)
            val to = max(from + 1, edge(i + 1).toInt()).coerceAtMost(bins)
            var peak = 0.0
            for (k in from until to) peak = max(peak, hypot(fft[2 * k].toDouble(), fft[2 * k + 1].toDouble()))
            // High notes carry less energy, so lift them a little.
            val db = 20 * log10(peak + 1e-3) + 10 * i / out.size
            val byEar = ((db - 6) / 38).coerceIn(0.0, 1.0)
            val plain = 10.0.pow((db - 44) / 20).coerceIn(0.0, 1.0)
            out[i] = (byEar + (plain - byEar) * linear).toFloat()
        }
    }

    private const val LOW = 45.0
    private const val HIGH = 14_000.0
}

/** The same sound in four versions, so that things drawn from them differ but all belong to the song. */
class Versions(private val live: FloatArray) {
    /** [live] as it was [BEHIND] milliseconds ago. */
    private val ghost = FloatArray(live.size)
    /** Only the slow swells. */
    private val slow = FloatArray(live.size)
    /** Only the sudden hits: what rises above [slow]. */
    private val hits = FloatArray(live.size)

    val all = arrayOf(live, ghost, slow, hits)

    private val past = Array(SLOTS) { FloatArray(live.size) }
    private val times = LongArray(SLOTS)
    private var written = 0
    private var read = 0

    fun clear() {
        written = 0; read = 0
        ghost.fill(0f); slow.fill(0f); hits.fill(0f)
    }

    fun step(now: Long, dt: Float) {
        // One entry every 8 ms at most, so the slots always cover more than the delay.
        if (written == 0 || now - times[(written - 1) % SLOTS] >= 8) {
            live.copyInto(past[written % SLOTS])
            times[written % SLOTS] = now
            written++
        }
        while (read < written && times[read % SLOTS] <= now - BEHIND) past[read++ % SLOTS].copyInto(ghost)
        val k = 1 - exp(-dt * 2f)
        for (i in live.indices) {
            slow[i] += (live[i] - slow[i]) * k
            hits[i] = ((live[i] - slow[i]) * 2.2f).coerceIn(0f, 1f)
        }
    }

    companion object {
        const val BEHIND = 1000L
        private const val SLOTS = 256
    }
}
