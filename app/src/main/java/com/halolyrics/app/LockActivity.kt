package com.halolyrics.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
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
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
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
 * With [Prefs.invert] the halves change places.
 *
 * Left alone, the clock fades and the lyrics move into its place. Then a single tap anywhere only brings it back, while
 * swipes and double taps work without it. The lock at the bottom keeps taps
 * from pausing the music or jumping to a line until it is slid back. Swipes and double taps still work then.
 */
class LockActivity : Activity() {
    private lateinit var clock: TextClock
    private var shownClock: Clock? = null
    private val stayOn by lazy { StayOn(window) }
    private lateinit var song: Marquee
    private lateinit var tip: TextView
    private lateinit var lyrics: LyricsView
    private lateinit var root: LinearLayout
    private lateinit var slide: SlideLock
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
            1 -> if (controlsLocked) { stillLocked(); glimpse() } else if (asleep) wake() else if (Playback.playing) {
                pausedHere = SystemClock.elapsedRealtime()
                Playback.pause()
                show(R.drawable.ic_pause, "Paused", 5000)
                used(Tip.PLAY, turned("Paused. Tap the top half to play"))
            } else { Playback.play(); show(R.drawable.ic_play, "Playing", 2000); used(Tip.PLAY) }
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
    /** A swipe from the very top is for the hidden status bar, not this screen. */
    private var fromEdge = false
    private lateinit var flash: TextView
    /** When a tap here paused the music, so the screen can stay for the tap that resumes it. */
    private var pausedHere = 0L
    private val background = HaloBackground(showArt = true)
    private val onChange: () -> Unit = {
        background.invalidateSelf()
        song.text = Playback.song?.let { listOf(it.title, it.artist).filter(String::isNotBlank).joinToString(" · ") }.orEmpty()
        if (started) tipForSong()
        val still = Prefs.still
        lyrics.still = still; background.still = still; song.still = still; slide.still = still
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
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = this@LockActivity.background
            addView(lyrics, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(song, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(44).toInt(); rightMargin = leftMargin })
            setOnApplyWindowInsetsListener { v, i ->
                // As if the status bar were there, so that nothing jumps when it is swiped in.
                val b = i.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom + dp(12).toInt()); i
            }
        }
        root.setOnTouchListener { _, e -> touch(root, e); true }
        flash = label(26f, Color.WHITE).apply {
            alpha = 0f; maxLines = 2
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(dp(12), 0f, 0f, 0xc0000000.toInt())
        }
        slide = SlideLock(this).apply {
            locked = controlsLocked
            onHeld = { wake() }
            onPath = { song.alpha = 1 - it }
            onChange = {
                controlsLocked = it
                taps = 0
                main.removeCallbacks(act)
                wake()
                if (it) showTip(LOCKED, 3000) else used(Tip.LOCK, "Unlocked")
            }
        }
        setContentView(FrameLayout(this).apply {
            addView(root, FrameLayout.LayoutParams(-1, -1))
            addView(clock, FrameLayout.LayoutParams(-1, -2))
            addView(volumeBar, FrameLayout.LayoutParams(-1, dp(20).toInt()))
            addView(tip, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                leftMargin = dp(16).toInt(); rightMargin = leftMargin
            })
            addView(flash, FrameLayout.LayoutParams(-1, -2))
            addView(slide, FrameLayout.LayoutParams(-1, dp(56).toInt()))
            // Keep Android's back gesture off the edges here, so that sideways swipes and the lock can start there. It allows 200 dp.
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                val y = (v.height * if (Prefs.invert) .7f else .25f).toInt()
                flash.translationY = v.height * if (Prefs.invert) .7f else .28f
                slide.translationY = (song.top + song.bottom - slide.height) / 2f
                val bottom = slide.translationY.toInt()
                v.systemGestureExclusionRects = listOf(
                    Rect(0, y - dp(72).toInt(), v.width, y + dp(72).toInt()), Rect(0, bottom, v.width, bottom + slide.height))
                place()
            }
        })
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.statusBars())
        }
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        Playback.listen(onChange)
        onChange()
    }

    /** Every time the screen turns on, it begins with the clock, unless locked. */
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) {
                lifting?.cancel()
                peeking?.cancel()
                peek = 0f
                goal = if (controlsLocked) 1f else 0f
                lift = goal
                asleep = false
                place()
            }
            wake(ARRIVED)
        }
    }

    override fun onResume() {
        super.onResume()
        val waiting = pausedHere > 0 && SystemClock.elapsedRealtime() - pausedHere < STAY_PAUSED
        if (!Playback.playing && !waiting) finish()
        wake(ARRIVED)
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (controlsLocked && Prefs.extremeLock) { wake(); stillLocked() } else @Suppress("DEPRECATION") super.onBackPressed()
    }

    /** Going home closes it, so it doesn't linger behind other apps. */
    override fun onUserLeaveHint() = finish()

    override fun onDestroy() {
        lifting?.cancel()
        peeking?.cancel()
        unregisterReceiver(screen)
        main.removeCallbacksAndMessages(null)
        stayOn.stop()
        speed?.recycle()
        speed = null
        Playback.unlisten(onChange)
        super.onDestroy()
    }

    /** A tap that the lock keeps from pausing the music or jumping to a line. */
    private fun stillLocked() = slide.nudge()

    private fun touch(root: View, e: MotionEvent) {
        if (controlsLocked && Prefs.extremeLock) {
            // Only show the way out.
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { wake(); stillLocked() }
            return
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                main.removeCallbacks(act)
                main.removeCallbacks(sleep)
                downX = e.x; downY = e.y; lastY = e.y; moved = false
                fromEdge = e.y < root.paddingTop
                zone = when {
                    e.y > song.top - dp(40) -> Zone.CLOSE
                    (e.y < root.height / 2f) != Prefs.invert -> Zone.MUSIC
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
                    if (!asleep) wake()
                }
                if (moved && zone == Zone.LYRICS && !fromEdge) lyrics.drag(lastY - e.y)
                if (moved && zone == Zone.MUSIC && !sideways && !fromEdge) changeVolume(root, downY - e.y)
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                // Without the clock, swipes and double taps work as ever and leave it away. Only a single tap brings it back,
                // and does nothing else. In the music half that waits until it can't become a double tap.
                val away = asleep
                if (!away) wake()
                val short = e.eventTime - e.downTime < 400
                if (!moved && e.eventTime >= deafUntil) {
                    when {
                        zone == Zone.MUSIC && short -> tapped(e.x / root.width)
                        controlsLocked -> { stillLocked(); glimpse() }
                        away -> { wake(); deafUntil = e.eventTime + 400 } // a second tap in the same go is no command either
                        !short || e.y >= song.top -> {}
                        lyrics.tap(e.y - lyrics.top) -> used(Tip.JUMP)
                    }
                }
                if (moved && zone == Zone.MUSIC && sideways && abs(e.x - downX) > dp(60)) {
                    if (e.x < downX) { Playback.next(); show(R.drawable.ic_next, "Next", 2000) } else { Playback.previous(); show(R.drawable.ic_prev, "Previous", 2000) }
                    used(Tip.SONG)
                }
                if (moved && zone == Zone.MUSIC && !sideways && !fromEdge) used(Tip.VOLUME)
                if (moved && zone == Zone.CLOSE && downY - e.y > dp(60)) finish()
                if (moved && zone == Zone.LYRICS && !fromEdge) {
                    speed?.computeCurrentVelocity(1000)
                    lyrics.fling(speed?.yVelocity ?: 0f)
                    used(Tip.SCROLL)
                }
                if (zone != Zone.MUSIC) lyrics.release()
                // Wait for a possible further tap before acting.
                if (taps > 0) main.postDelayed(act, TAP_GAP)
            }
            MotionEvent.ACTION_CANCEL -> { taps = 0; if (!asleep) wake(); if (zone != Zone.MUSIC) lyrics.release() }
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
        flash.contentDescription = null
        val picture = if (heart) getDrawable(R.drawable.ic_heart)?.apply { setBounds(0, 0, dp(88).toInt(), dp(76).toInt()) } else null
        flash.setCompoundDrawables(null, picture, null, null)
        flash.textSize = if (heart || what.length > 16) 16f else 26f
        flash.gravity = when { !what.endsWith(" s") -> Gravity.CENTER; side < 0 -> Gravity.START; else -> Gravity.END }
        popUp(650)
    }

    /** Shows a button for what just happened to the music, for [stay] milliseconds. */
    private fun show(icon: Int, what: String, stay: Long) {
        flash.text = ""
        flash.contentDescription = what
        val disc = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x59000000) }
        val picture = LayerDrawable(arrayOf(disc, getDrawable(icon))).apply {
            val edge = dp(20).toInt()
            setLayerInset(1, edge, edge, edge, edge)
            setBounds(0, 0, dp(88).toInt(), dp(88).toInt())
        }
        flash.setCompoundDrawables(null, picture, null, null)
        flash.gravity = Gravity.CENTER
        popUp(stay)
    }

    private fun popUp(stay: Long) {
        flash.animate().cancel()
        flash.alpha = 1f
        flash.scaleX = if (Prefs.still) 1f else .8f; flash.scaleY = flash.scaleX
        flash.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(ms(150)).withEndAction {
            flash.animate().alpha(0f).setStartDelay(stay).setDuration(ms(350))
        }
    }

    // The clock, and with it the controls

    private var asleep = false
    private var deafUntil = 0L
    private val sleep: Runnable = Runnable {
        if (!getSystemService(PowerManager::class.java).isInteractive) return@Runnable // turning on starts the wait again
        asleep = true
        taps = 0
        liftTo(1f, 2500)
    }

    /** 0 with the clock and controls showing, 1 with them gone and the lyrics moved. */
    private var lift = if (controlsLocked) 1f else 0f
    private var goal = lift // where it is going
    private var lifting: ValueAnimator? = null

    private fun liftTo(to: Float, time: Long) {
        goal = to
        lifting?.cancel()
        lifting = ValueAnimator.ofFloat(lift, to).apply {
            duration = ms((time * abs(to - lift)).toLong())
            interpolator = if (to == 1f) AccelerateDecelerateInterpolator() else DecelerateInterpolator()
            addUpdateListener { lift = it.animatedValue as Float; place() }
            start()
        }
    }

    /** How much of the clock shows for a moment while locked. */
    private var peek = 0f
    private var peeking: ValueAnimator? = null

    private val endPeek = Runnable { peek = 0f; place() }

    /** The clock comes in, stays a moment and goes, while the lyrics stay. */
    private fun glimpse() {
        if (lift < 1) return // it is still on its way out
        hideTip.run() // it is in the same place
        if (Prefs.still) {
            main.removeCallbacks(endPeek)
            main.postDelayed(endPeek, GLIMPSE)
            peek = 1f
            return place()
        }
        val from = peek
        peeking?.cancel()
        peeking = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = GLIMPSE
            interpolator = null // steady, so the parts below are parts of the time
            addUpdateListener {
                val q = it.animatedValue as Float
                peek = if (q < .75f) (from + q / .13f).coerceAtMost(1f) else (1 - q) / .25f
                place()
            }
            start()
        }
    }

    private fun place() {
        background.lift = lift
        val h = root.height
        val edge = background.artEdge(root.width, h)
        val gone = 1 - peek
        val top = root.paddingTop + dp(20)
        clock.translationY = top - lift * h * .16f * gone * gone * gone
        val under = top + (if (clock.visibility == View.GONE) 0 else clock.height) + dp(4)
        if (Prefs.invert) {
            // The clock takes the lyrics' space at the top, so they reach down to the middle of the album art while it shows.
            val middle = background.artCentre(h)
            lyrics.floor = middle + (edge - middle) * lift - lyrics.top
            lyrics.roof = (under - lyrics.top) * max(1 - lift, peek)
            tip.translationY = song.top - dp(8) - tip.height
            volumeBar.translationY = tip.translationY - volumeBar.height
        } else {
            lyrics.floor = edge - lyrics.top // the lyrics begin at the picture, with or without the clock
            tip.translationY = under + lift * (root.paddingTop + dp(4) - under)
            volumeBar.translationY = tip.translationY + tip.height
        }
        clock.alpha = max(1 - lift * 1.25f, peek).coerceIn(0f, 1f)
        slide.shown = 1 - lift
        // Halfway across the space beside the album art, with or without the clock.
        lyrics.ringAt = (background.artFade(root.width, h) + if (Prefs.invert) root.paddingTop else song.top) / 2 - lyrics.top
    }

    private val hideLock = Runnable { slide.resting = true }

    /** Brings back the clock, faster than it left, and starts waiting again. While locked the clock stays away instead. */
    private fun wake(stay: Long = CLOCK_STAYS) {
        main.removeCallbacks(sleep)
        asleep = false
        slide.resting = false
        main.removeCallbacks(hideLock)
        if (controlsLocked) {
            main.postDelayed(hideLock, LOCK_STAYS)
            if (goal != 1f) liftTo(1f, 1200)
            return
        }
        if (goal != 0f) liftTo(0f, 500)
        main.postDelayed(sleep, stay)
    }

    // Tips, for the first songs after they are turned on

    private var started = false
    private var tipUntil = 0L
    private val hideTip = Runnable { tip.animate().alpha(0f).setDuration(ms(500)) }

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
        tip.animate().alpha(1f).setDuration(ms(300))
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
            animate().alpha(0f).setStartDelay(900).setDuration(ms(400))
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
        /** How long an animation takes: no time when they are turned off. */
        fun ms(time: Long) = if (Prefs.still) 0L else time
        const val TAP_GAP = 300L
        const val LOCKED = "Taps are locked. Slide the lock to the left to unlock"
        /** Stays on when the screen closes and opens again, as it does with every press of the power button. */
        var controlsLocked = false
        const val CLOCK_STAYS = 15_000L // after a touch
        const val GLIMPSE = 3_000L // the clock after a tap while locked
        const val LOCK_STAYS = 10_000L // the closed lock
        const val ARRIVED = 2_000L // after the screen turns on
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
