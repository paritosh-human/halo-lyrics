package com.halolyrics.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lyrics that take over the screen when the phone wakes during a song. It stays through a fingerprint or face unlock,
 * which often happens in the same press. Swipe up from the song name at the bottom, or go back, to leave.
 *
 * The top half controls the music: tap to pause or play, double tap to like, or at the sides to skip 10 seconds. Swipe
 * sideways to change the song, up or down for the volume. The bottom half is for the lyrics: swipe to scroll, tap a line to go to it.
 *
 * Left alone, the clock fades. Then a tap anywhere only brings it back, so a stray touch doesn't change the music.
 */
class LockActivity : Activity() {
    private lateinit var clock: TextClock
    private var shownClock: Clock? = null
    private val stayOn by lazy { StayOn(window) }
    private lateinit var song: Marquee
    private lateinit var tip: TextView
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
            1 -> if (Playback.playing) {
                pausedHere = SystemClock.elapsedRealtime()
                Playback.pause()
                used(Tip.PLAY, "Paused. Tap the top half to play")
            } else { Playback.play(); used(Tip.PLAY) }
            2 -> if (side == 0) when (Playback.like()) {
                Playback.Like.DONE -> { flash("", heart = true); used(Tip.LIKE) }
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
        song.text = Playback.song?.let { listOf(it.title, it.artist).filter(String::isNotBlank).joinToString(" · ") }.orEmpty()
        if (started) tipForSong()
        stayOn.update()
        if (Prefs.clock !== shownClock) {
            shownClock = Prefs.clock.also { it.applyTo(clock) }
            clock.visibility = if (Prefs.clock.hidden) View.GONE else View.VISIBLE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        clock = TextClock(this).apply { setTextColor(Color.WHITE); gravity = Gravity.CENTER }
        song = Marquee(this, 15f, WHITE_70, centered = true).apply { setPadding(dp(24).toInt(), dp(4).toInt(), dp(24).toInt(), dp(4).toInt()) }
        tip = label(14f, Color.WHITE).apply {
            alpha = 0f; maxLines = 2
            background = GradientDrawable().apply { cornerRadius = dp(16); setColor(0x66000000); setStroke(dp(1).toInt(), 0x30ffffff) }
            setPadding(dp(14).toInt(), dp(7).toInt(), dp(14).toInt(), dp(7).toInt())
        }
        lyrics = LyricsView(this)
        volumeBar = VolumeBar(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = this@LockActivity.background
            addView(clock, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20).toInt() })
            addView(tip, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(4).toInt(); leftMargin = dp(16).toInt(); rightMargin = leftMargin
            })
            addView(volumeBar, LinearLayout.LayoutParams(-1, dp(20).toInt()))
            addView(lyrics, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(song, LinearLayout.LayoutParams(-1, -2))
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
        wake()
        tipForSong()
    }

    override fun onStart() {
        super.onStart()
        Overlay.screenShown()
        started = true
        val left = songTipUntil - SystemClock.uptimeMillis()
        if (left > 1000 && Playback.song == tippedSong) showTip(songTipText, left) // it was cut short
        tipForSong()
    }

    override fun onStop() {
        Overlay.screenHidden()
        started = false
        main.removeCallbacks(sleep)
        main.removeCallbacks(songTip)
        waitingSong = null
        super.onStop()
    }

    /** Going home closes it, so it doesn't linger behind other apps. */
    override fun onUserLeaveHint() = finish()

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        stayOn.stop()
        speed?.recycle()
        speed = null
        Playback.unlisten(onChange)
        super.onDestroy()
    }

    private fun touch(root: View, e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                main.removeCallbacks(act)
                main.removeCallbacks(sleep)
                downX = e.x; downY = e.y; lastY = e.y; moved = false
                zone = when {
                    e.y < root.height / 2f -> Zone.MUSIC
                    e.y > song.top - dp(40) -> Zone.CLOSE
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
                    wake()
                }
                if (moved && zone == Zone.LYRICS) lyrics.drag(lastY - e.y)
                if (moved && zone == Zone.MUSIC && !sideways) changeVolume(root, downY - e.y)
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                val woken = asleep || e.eventTime < deafUntil
                if (asleep) deafUntil = e.eventTime + 400 // a second tap in the same go is no command either
                wake()
                if (!woken && !moved && e.eventTime - e.downTime < 400) {
                    if (zone == Zone.MUSIC) tapped(e.x / root.width) else if (e.y < song.top && lyrics.tap(e.y - lyrics.top)) used(Tip.JUMP)
                }
                if (moved && zone == Zone.MUSIC && sideways && abs(e.x - downX) > dp(60)) {
                    if (e.x < downX) { Playback.next(); flash("Next") } else { Playback.previous(); flash("Previous") }
                    used(Tip.SONG)
                }
                if (moved && zone == Zone.MUSIC && !sideways) used(Tip.VOLUME)
                if (moved && zone == Zone.CLOSE && downY - e.y > dp(60)) finish()
                if (moved && zone == Zone.LYRICS) {
                    speed?.computeCurrentVelocity(1000)
                    lyrics.fling(speed?.yVelocity ?: 0f)
                    used(Tip.SCROLL)
                }
                if (zone != Zone.MUSIC) lyrics.release()
                // Wait for a possible further tap before acting.
                if (taps > 0) main.postDelayed(act, TAP_GAP)
            }
            MotionEvent.ACTION_CANCEL -> { taps = 0; wake(); if (zone != Zone.MUSIC) lyrics.release() }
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
            used(Tip.SKIP)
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

    // The clock, and with it the controls

    private var asleep = false
    private var deafUntil = 0L
    private val sleep = Runnable {
        asleep = true
        taps = 0
        clock.animate().alpha(0f).setDuration(2500)
    }

    /** Shows the clock and starts waiting again. Without a clock there would be no sign of sleep, so then it never does. */
    private fun wake() {
        main.removeCallbacks(sleep)
        if (asleep) clock.animate().alpha(1f).setDuration(450)
        asleep = false
        if (!Prefs.clock.hidden) main.postDelayed(sleep, CLOCK_STAYS)
    }

    // Tips, for the first songs after they are turned on

    private var started = false
    private var tipUntil = 0L
    private val hideTip = Runnable { tip.animate().alpha(0f).setDuration(500) }

    private val songTip = Runnable {
        // It can open while the screen is still off, where nobody would see the tip.
        val seen = started && getSystemService(PowerManager::class.java).isInteractive
        if (seen && Prefs.tipsLeft > 0) {
            tippedSong = waitingSong
            songTipText = Prefs.nextTip().text
            songTipUntil = SystemClock.uptimeMillis() + SONG_TIP
            showTip(songTipText, SONG_TIP)
        }
        waitingSong = null
    }
    private var waitingSong: Song? = null

    /** Each new song brings the next tip. */
    private fun tipForSong() {
        val s = Playback.song
        if (s == null || s == tippedSong || s == waitingSong || Prefs.tipsLeft == 0) return
        waitingSong = s
        main.removeCallbacks(songTip)
        main.postDelayed(songTip, max(600L, tipUntil - SystemClock.uptimeMillis())) // after the tip for a swipe, if any
    }

    /** A control was used, so show its own tip. */
    private fun used(t: Tip, text: String = t.text) {
        if (Prefs.tipsLeft == 0) return
        showTip(text, 4000)
        tipUntil = SystemClock.uptimeMillis() + 3000
    }

    private fun showTip(text: String, stay: Long) {
        tip.text = text
        tip.animate().alpha(1f).setDuration(300)
        main.removeCallbacks(hideTip)
        main.postDelayed(hideTip, stay)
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
        const val CLOCK_STAYS = 15_000L
        /** The song that last brought a tip, so that waking the phone again during it doesn't use up another. */
        var tippedSong: Song? = null
        const val SONG_TIP = 10_000L
        var songTipText = ""
        var songTipUntil = 0L
        const val STAY_PAUSED = StayOn.AFTER_PAUSE
    }

    private fun label(size: Float, color: Int) = TextView(this).apply {
        textSize = size; setTextColor(color); gravity = Gravity.CENTER; maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(dp(24).toInt(), dp(4).toInt(), dp(24).toInt(), dp(4).toInt())
    }
}
