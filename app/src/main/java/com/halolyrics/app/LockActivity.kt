package com.halolyrics.app

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import kotlin.math.hypot

/**
 * Lyrics that take over the screen when the phone wakes during a song. It stays through a fingerprint or face unlock,
 * which often happens in the same press. Swipe up, or go back, for the normal lock screen or the phone.
 *
 * Tap to pause, double tap to play, triple tap for the previous song.
 */
class LockActivity : Activity() {
    private lateinit var song: TextView
    private lateinit var hint: TextView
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
        hint.text = if (Playback.playing) "Tap to pause · Swipe up to close" else "Paused · Double tap to play"
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        song = label(15f, WHITE_70)
        hint = label(13f, WHITE_70)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = this@LockActivity.background
            addView(TextClock(context).apply {
                format12Hour = "h:mm"; format24Hour = "H:mm"
                textSize = 56f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(32).toInt() })
            addView(song)
            addView(LyricsView(context), LinearLayout.LayoutParams(-1, 0, 1f))
            addView(hint)
            setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom + dp(12).toInt()); i
            }
        }
        var downX = 0f
        var downY = 0f
        root.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; main.removeCallbacks(act) }
                MotionEvent.ACTION_UP -> {
                    if (hypot(e.x - downX, e.y - downY) < dp(16) && e.eventTime - e.downTime < 400) {
                        taps++
                    } else if (downY - e.y > dp(80)) finish()
                    // Wait for a possible further tap before acting.
                    if (taps > 0) main.postDelayed(act, TAP_GAP)
                }
                MotionEvent.ACTION_CANCEL -> taps = 0
            }
            true
        }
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
        Playback.unlisten(onChange)
        super.onDestroy()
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
