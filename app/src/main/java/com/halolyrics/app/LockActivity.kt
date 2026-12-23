package com.halolyrics.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lyrics that take over the screen when the phone wakes during a song. It stays through a fingerprint or face unlock,
 * which often happens in the same press. Swipe up from the hint at the bottom, or go back, to leave.
 *
 * Tap to pause, double tap to play, triple tap for the previous song. Swiping changes the volume in the top half and
 * scrolls the lyrics below it.
 */
class LockActivity : Activity() {
    private lateinit var song: TextView
    private lateinit var hint: TextView
    private lateinit var lyrics: LyricsView
    private lateinit var volumeBar: VolumeBar
    private val audio by lazy { getSystemService(AudioManager::class.java) }

    private enum class Zone { VOLUME, LYRICS, CLOSE }
    private var zone = Zone.LYRICS
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var moved = false
    private var startVolume = 0
    private var speed: VelocityTracker? = null
    private val main = Handler(Looper.getMainLooper())
    private var taps = 0
    private val act = Runnable {
        when (taps) {
            1 -> { pausedHere = SystemClock.elapsedRealtime(); Playback.pause() }
            2 -> Playback.play()
            else -> Playback.previous()
        }
        taps = 0
    }
    /** When a tap here paused the music, so the screen can stay for the double tap that resumes it. */
    private var pausedHere = 0L
    private val background = HaloBackground(showArt = true)
    private val onChange: () -> Unit = {
        background.invalidateSelf()
        song.text = Playback.song?.let { listOf(it.title, it.artist).filter(String::isNotBlank).joinToString(" · ") }
        hint.text = if (Playback.playing) "Tap to pause · Swipe up here to close" else "Paused · Double tap to play"
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        song = label(15f, WHITE_70)
        hint = label(13f, WHITE_70)
        lyrics = LyricsView(this)
        volumeBar = VolumeBar(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = this@LockActivity.background
            addView(TextClock(context).apply {
                format12Hour = "h:mm"; format24Hour = "H:mm"
                textSize = 56f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(32).toInt() })
            addView(song)
            addView(volumeBar, LinearLayout.LayoutParams(-1, dp(20).toInt()))
            addView(lyrics, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(hint)
            setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom + dp(12).toInt()); i
            }
        }
        root.setOnTouchListener { _, e -> touch(root, e); true }
        setContentView(root)
        Playback.listen(onChange)
        onChange()
    }

    override fun onResume() {
        super.onResume()
        val waiting = pausedHere > 0 && SystemClock.elapsedRealtime() - pausedHere < STAY_PAUSED
        if (!Playback.playing && !waiting) finish()
    }

    override fun onStart() {
        super.onStart()
        Overlay.screenShown()
    }

    override fun onStop() {
        Overlay.screenHidden()
        super.onStop()
    }

    /** Going home closes it, so it doesn't linger behind other apps. */
    override fun onUserLeaveHint() = finish()

    override fun onDestroy() {
        main.removeCallbacks(act)
        speed?.recycle()
        speed = null
        Playback.unlisten(onChange)
        super.onDestroy()
    }

    private fun touch(root: View, e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                main.removeCallbacks(act)
                downX = e.x; downY = e.y; lastY = e.y; moved = false
                zone = when {
                    e.y < root.height / 2f -> Zone.VOLUME
                    e.y > hint.top - dp(40) -> Zone.CLOSE
                    else -> Zone.LYRICS
                }
                startVolume = Playback.volume(audio)
                speed?.recycle()
                speed = VelocityTracker.obtain().apply { addMovement(e) }
            }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                if (!moved && hypot(e.x - downX, e.y - downY) > dp(12)) { moved = true; lastY = e.y }
                if (moved && zone == Zone.LYRICS) lyrics.drag(lastY - e.y)
                if (moved && zone == Zone.VOLUME) changeVolume(root, downY - e.y)
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                if (!moved && e.eventTime - e.downTime < 400) taps++
                if (moved && zone == Zone.CLOSE && downY - e.y > dp(60)) finish()
                if (moved && zone == Zone.LYRICS) {
                    speed?.computeCurrentVelocity(1000)
                    lyrics.fling(speed?.yVelocity ?: 0f)
                    lyrics.release()
                }
                // Wait for a possible further tap before acting.
                if (taps > 0) main.postDelayed(act, TAP_GAP)
            }
            MotionEvent.ACTION_CANCEL -> { taps = 0; if (zone == Zone.LYRICS) lyrics.release() }
        }
    }

    /** Swiping across 40% of the screen's height covers the whole range. */
    private fun changeVolume(root: View, up: Float) {
        val top = Playback.maxVolume(audio)
        val v = (startVolume + (up / (root.height * .4f) * top).roundToInt()).coerceIn(0, top)
        if (v != Playback.volume(audio)) {
            Playback.setVolume(audio, v)
            root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        volumeBar.show(v / top.toFloat())
    }

    /** A thin bar that shows the volume while it changes. */
    private class VolumeBar(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var level = 0f

        init { alpha = 0f }

        fun show(v: Float) {
            level = v
            contentDescription = "Volume ${(v * 100).roundToInt()}%"
            animate().cancel()
            alpha = 1f
            animate().alpha(0f).setStartDelay(900).setDuration(400)
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val w = min(width * .5f, context.dp(200))
            val h = context.dp(4)
            val x = (width - w) / 2
            val y = (height - h) / 2
            paint.color = 0x40ffffff
            c.drawRoundRect(x, y, x + w, y + h, h / 2, h / 2, paint)
            paint.color = Prefs.theme.accent
            c.drawRoundRect(x, y, x + w * level, y + h, h / 2, h / 2, paint)
        }
    }

    private companion object {
        const val TAP_GAP = 300L
        const val STAY_PAUSED = 10 * 60_000L
    }

    private fun label(size: Float, color: Int) = TextView(this).apply {
        textSize = size; setTextColor(color); gravity = Gravity.CENTER; maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(dp(24).toInt(), dp(4).toInt(), dp(24).toInt(), dp(4).toInt())
    }
}
