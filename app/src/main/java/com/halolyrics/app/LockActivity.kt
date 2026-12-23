package com.halolyrics.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lyrics that take over the screen when the phone wakes during a song. It stays through a fingerprint or face unlock,
 * which often happens in the same press. Swipe up from the hint at the bottom, or go back, to leave.
 *
 * The top half controls the music: tap to pause or play, double tap to like, or at the sides to skip 10 seconds. Swipe
 * sideways to change the song, up or down for the volume. The bottom half is for the lyrics: swipe to scroll, tap a line to go to it.
 */
class LockActivity : Activity() {
    private lateinit var clock: TextClock
    private var shownClock: Clock? = null
    private lateinit var song: TextView
    private lateinit var hint: TextView
    private lateinit var lyrics: LyricsView
    private lateinit var volumeBar: VolumeBar
    private val audio by lazy { getSystemService(AudioManager::class.java) }

    private enum class Zone { MUSIC, LYRICS, CLOSE }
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
            1 -> if (Playback.playing) { pausedHere = SystemClock.elapsedRealtime(); Playback.pause() } else Playback.play()
            2 -> if (side == 0) when (Playback.like()) {
                Playback.Like.DONE -> flash("", heart = true)
                Playback.Like.ALREADY -> flash("Already liked", heart = true)
                Playback.Like.UNAVAILABLE -> flash("This music app doesn't let other apps like songs")
            }
        }
        taps = 0
    }
    /** Where the first tap was: -1 for the left third, 0 for the middle, 1 for the right third. */
    private var side = 0
    private var sideways = false
    private lateinit var flash: TextView
    /** When a tap here paused the music, so the screen can stay for the tap that resumes it. */
    private var pausedHere = 0L
    private val background = HaloBackground(showArt = true)
    private val onChange: () -> Unit = {
        background.invalidateSelf()
        song.text = Playback.song?.let { listOf(it.title, it.artist).filter(String::isNotBlank).joinToString(" · ") }
        hint.text = if (Playback.playing) "Tap the top half to pause · Swipe up here to close" else "Paused · Tap the top half to play"
        if (Prefs.clock !== shownClock) {
            shownClock = Prefs.clock.also { it.applyTo(clock) }
            clock.visibility = if (Prefs.clock.hidden) View.GONE else View.VISIBLE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        clock = TextClock(this).apply { setTextColor(Color.WHITE); gravity = Gravity.CENTER }
        song = label(15f, WHITE_70)
        hint = label(13f, WHITE_70)
        lyrics = LyricsView(this)
        volumeBar = VolumeBar(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = this@LockActivity.background
            addView(clock, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(32).toInt() })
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
        flash = label(26f, Color.WHITE).apply {
            alpha = 0f; maxLines = 2
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(dp(12), 0f, 0f, 0xc0000000.toInt())
        }
        setContentView(FrameLayout(this).apply {
            addView(root, FrameLayout.LayoutParams(-1, -1))
            addView(flash, FrameLayout.LayoutParams(-1, -2))
            // Keep Android's back gesture off the edges here, so that sideways swipes can start there. It allows 200 dp.
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                val y = v.height / 4
                flash.translationY = v.height * .28f
                v.systemGestureExclusionRects = listOf(Rect(0, y - dp(100).toInt(), v.width, y + dp(100).toInt()))
            }
        })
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
                    e.y < root.height / 2f -> Zone.MUSIC
                    e.y > hint.top - dp(40) -> Zone.CLOSE
                    else -> Zone.LYRICS
                }
                if (zone != Zone.MUSIC) lyrics.hold()
                startVolume = Playback.volume(audio)
                speed?.recycle()
                speed = VelocityTracker.obtain().apply { addMovement(e) }
            }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                if (!moved && hypot(e.x - downX, e.y - downY) > dp(12)) {
                    moved = true; lastY = e.y; taps = 0
                    sideways = abs(e.x - downX) > abs(e.y - downY)
                }
                if (moved && zone == Zone.LYRICS) lyrics.drag(lastY - e.y)
                if (moved && zone == Zone.MUSIC && !sideways) changeVolume(root, downY - e.y)
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                if (!moved && e.eventTime - e.downTime < 400) {
                    if (zone == Zone.MUSIC) tapped(e.x / root.width) else if (e.y < hint.top) lyrics.tap(e.y - lyrics.top)
                }
                if (moved && zone == Zone.MUSIC && sideways && abs(e.x - downX) > dp(60)) {
                    if (e.x < downX) { Playback.next(); flash("Next") } else { Playback.previous(); flash("Previous") }
                }
                if (moved && zone == Zone.CLOSE && downY - e.y > dp(60)) finish()
                if (moved && zone == Zone.LYRICS) {
                    speed?.computeCurrentVelocity(1000)
                    lyrics.fling(speed?.yVelocity ?: 0f)
                }
                if (zone != Zone.MUSIC) lyrics.release()
                // Wait for a possible further tap before acting.
                if (taps > 0) main.postDelayed(act, TAP_GAP)
            }
            MotionEvent.ACTION_CANCEL -> { taps = 0; if (zone != Zone.MUSIC) lyrics.release() }
        }
    }

    /** A tap at [x], from 0 to 1 across the screen. At the sides, each tap after the first skips another 10 seconds. */
    private fun tapped(x: Float) {
        val here = if (x < 1 / 3f) -1 else if (x > 2 / 3f) 1 else 0
        if (taps == 0 || here != side) taps = 0
        side = here
        taps++
        if (side != 0 && taps > 1) {
            Playback.seekTo((Playback.position() + side * 10).coerceAtLeast(0.0))
            flash("${if (side > 0) "+" else "\u2212"}${(taps - 1) * 10} s")
        }
    }

    /** Shows [what] just happened, on the side it was asked for. */
    private fun flash(what: String, heart: Boolean = false) {
        flash.text = what
        val picture = if (heart) getDrawable(R.drawable.ic_heart)?.apply { setBounds(0, 0, dp(88).toInt(), dp(76).toInt()) } else null
        flash.setCompoundDrawables(null, picture, null, null)
        flash.textSize = if (heart || what.length > 16) 16f else 26f
        flash.gravity = when { !what.endsWith(" s") -> Gravity.CENTER; side < 0 -> Gravity.START; else -> Gravity.END }
        flash.animate().cancel()
        flash.alpha = 1f
        flash.scaleX = .8f; flash.scaleY = .8f
        flash.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(150).withEndAction {
            flash.animate().alpha(0f).setStartDelay(650).setDuration(350)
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
