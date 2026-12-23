package com.halolyrics.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Finds music in the tiny shaking that the phone's own speaker gives the phone. The motion sensor can only follow slow
 * vibration, so this sees the rhythm and the low notes, and not the words. Nothing is kept: only how strongly each
 * band shakes right now. It takes a few seconds to learn the sensor's own noise, unless it can take that from [before].
 */
class Tremor(private val bands: Int, before: Tremor? = null) {
    /** How strongly each band shakes, 0 to 1, low to high. */
    @Volatile var levels = FloatArray(bands); private set
    /** Whether there is music in the shaking, rather than only the sensor's own noise or a moving hand. */
    @Volatile var music = false; private set

    private val past = Array(3) { FloatArray(N) }
    private var count = 0
    private var last = 0L
    private var gap = 0.0
    private val power = FloatArray(BINS)
    private val floor: FloatArray = before?.floor?.copyOf() ?: FloatArray(BINS)
    private var warm: Int = before?.warm ?: 0
    private var peak = 6f
    private var signal = 0f

    /** One reading of the sensor, in m/s², at [time] in nanoseconds. [linear] is as in [Prefs.ringHeight], 0 to 1. */
    fun add(time: Long, x: Float, y: Float, z: Float, linear: Float) {
        val dt = (time - last) / 1e9
        last = time
        if (dt <= 0 || dt > .1) { count = 0; gap = 0.0; signal = 0f; music = false } // the first one, or a break
        else gap = if (gap == 0.0) dt else gap + (dt - gap) * .02
        val i = count++ % N
        past[0][i] = x; past[1][i] = y; past[2][i] = z
        if (count >= 2 * N && count % HOP == 0) analyse((HOP * gap).toFloat(), linear)
    }

    private fun analyse(dt: Float, linear: Float) {
        val now = FloatArray(BINS)
        for (axis in past) {
            val mean = axis.average().toFloat()
            for (k in 1 until BINS) {
                var re = 0f
                var im = 0f
                for (n in 0 until N) {
                    val v = (axis[(count + n) % N] - mean) * WINDOW[n]
                    re += v * COS[k * n % N]
                    im += v * SIN[k * n % N]
                }
                now[k] += re * re + im * im
            }
        }
        val width = 1 / (N * gap) // hertz per bin
        // A hand or a pocket moves the phone slowly but strongly, and that spills over everything else.
        val from = (LOWEST / width).toInt().coerceAtLeast(3)
        if (from > BINS / 2) { music = false; return } // too slow a sensor
        val moving = now[1] + now[2] > MOVING

        // The first readings only show how strong the sensor's own noise is.
        if (warm < WARM_UP) {
            warm++
            for (k in from until BINS) { floor[k] += (now[k] - floor[k]) / warm; power[k] = floor[k] }
            return
        }

        val db = FloatArray(BINS)
        for (k in from until BINS) {
            power[k] += (now[k] - power[k]) * if (now[k] > power[k]) .8f else .35f
            // The quietest it gets is the sensor's own noise.
            floor[k] = if (power[k] < floor[k]) floor[k] + (power[k] - floor[k]) * .03f else floor[k] * (1 + dt / 40)
            db[k] = 10 * log10(power[k] / floor[k]) - MARGIN
        }
        // One deep note is enough, so only the strongest bins count.
        val loud = (from until BINS).map { db[it].coerceAtLeast(0f) }.sortedDescending().take(5).average().toFloat()
        if (!moving) signal += (loud - signal) * (1 - exp(-dt / 1.5f))
        else signal *= exp(-dt / 3f)
        music = signal > if (music) 1.6f else 2.2f
        // Rises over a few beats and only so far, so that a tap on the phone doesn't flatten the music after it.
        val top = (loud * 1.6f).coerceIn(6f, 32f)
        peak = if (top > peak) peak + (top - peak) * .12f else max(6f, peak * exp(-dt / 8f))

        val out = FloatArray(bands)
        for (b in 0 until bands) {
            val at = from + b * (BINS - 1.001f - from) / (bands - 1)
            val k = at.toInt()
            val d = db[k] + (db[min(k + 1, BINS - 1)] - db[k]) * (at - k)
            val byEar = (d / peak).coerceIn(0f, 1f)
            val plain = if (d <= 0) 0f else 10f.pow((d - peak) / 20).coerceIn(0f, 1f)
            out[b] = if (moving) levels[b] * .8f else byEar + (plain - byEar) * linear
        }
        levels = out
    }

    companion object {
        const val N = 64
        private const val BINS = N / 2
        const val HOP = 8
        private const val LOWEST = 28.0 // hertz; hands shake below that
        private const val MARGIN = 4f // decibels above the noise before anything shows
        private const val WARM_UP = 40
        private const val MOVING = 400f
        private val WINDOW = FloatArray(N) { (.5 - .5 * cos(2 * PI * it / N)).toFloat() }
        private val COS = FloatArray(N) { cos(2 * PI * it / N).toFloat() }
        private val SIN = FloatArray(N) { sin(2 * PI * it / N).toFloat() }
    }
}

/** Runs a [Tremor] on the motion sensor, for as long as something asks for it. */
object Shake {
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var tremor: Tremor? = null
    private var before: Tremor? = null
    private var sensors: SensorManager? = null
    private var thread: HandlerThread? = null
    private val stop = Runnable { close() }
    private var checked = 0L
    private var speaker = false

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val t = tremor ?: return
            t.add(e.timestamp, e.values[0], e.values[1], e.values[2], Prefs.ringHeight / 2f)
        }
        override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
    }

    /** What the sensor feels now, or null without music in it. It stops by itself a second after the last call. */
    fun read(c: Context, now: Long): FloatArray? {
        if (now - checked > 2000) { checked = now; speaker = onSpeaker(c) }
        if (!speaker) { close(); return null }
        main.removeCallbacks(stop)
        main.postDelayed(stop, 1000)
        if (tremor == null) open(c)
        return tremor?.takeIf { it.music }?.levels
    }

    /** With headphones, any shaking comes from something else. */
    private fun onSpeaker(c: Context) = c.getSystemService(AudioManager::class.java)
        .getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in ELSEWHERE }

    private fun open(c: Context) {
        tremor = Tremor(Spectrum.BANDS, before)
        val m = c.applicationContext.getSystemService(SensorManager::class.java) ?: return
        val s = m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensors = m
        thread = HandlerThread("shake").apply { start() }
        runCatching { m.registerListener(listener, s, SensorManager.SENSOR_DELAY_FASTEST, 0, Handler(thread!!.looper)) }
            .onFailure { Log.w("Halo", "Can't use the motion sensor", it) }
    }

    private fun close() {
        if (tremor == null) return
        main.removeCallbacks(stop)
        sensors?.unregisterListener(listener)
        thread?.quitSafely()
        before = tremor
        sensors = null; thread = null; tremor = null
    }

    private val ELSEWHERE = setOf(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_HDMI,
    )
}
