package com.halolyrics.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Teaches the wake screen on a stand-in for it, so nothing here touches the real music. */
class TutorialActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(Stage(this) { finish() })
    }

    // The floating window would cover it.
    override fun onStart() { super.onStart(); Overlay.screenShown() }
    override fun onStop() { Overlay.screenHidden(); super.onStop() }

    override fun finish() {
        Prefs.tutorialSeen = true
        super.finish()
    }
}

/** [demo] is what the finger shows, over and over, until the person does it too. */
private enum class Step(val title: String, val detail: String, val demo: List<Stroke>) {
    PLAY("Tap the top half", "Pauses the music. Tap again to play.", listOf(tap(.9f, .5f, .3f), tap(2.2f, .5f, .3f))),
    LIKE("Double tap the middle", "Likes the song.", listOf(tap(.9f, .5f, .3f), tap(1.12f, .5f, .3f))),
    SKIP("Double tap a side", "Right jumps 10 seconds ahead, left goes back. Keep tapping to go further.",
        listOf(tap(.8f, .83f, .3f), tap(1.02f, .83f, .3f), tap(2.2f, .17f, .3f), tap(2.42f, .17f, .3f))),
    SONG("Swipe sideways in the top half", "Left for the next song, right for the previous one.",
        listOf(Stroke(.8f, .4f, .78f, .3f, .25f, .3f), Stroke(2.2f, .4f, .25f, .3f, .78f, .3f))),
    VOLUME("Swipe up or down in the top half", "Changes the volume.",
        listOf(Stroke(.7f, .7f, .5f, .4f, .5f, .2f), Stroke(2f, .7f, .5f, .2f, .5f, .4f))),
    SCROLL("Swipe the lyrics", "Look around freely. After 5 seconds they glide back.",
        listOf(Stroke(.8f, .8f, .5f, .7f, .5f, .56f))),
    JUMP("Tap a line", "The song jumps to it.", listOf(tap(1f, .4f, .69f))),
    CLOCK("Tap once to bring back the clock", "Left alone, it fades and the lyrics move up. Swipes and double taps work without it.",
        listOf(tap(2.8f, .5f, .5f))),
    LOCK("Slide the lock to the right", "The clock goes away, and a tap can't pause or jump to a line. Swipes and double taps still work.", listOf(Stroke(.8f, 1.1f, 0f, 1f, 1f, 1f))),
    UNLOCK("Slide it back to unlock", "The closed lock fades after 10 seconds. Tap anywhere to see it again.", listOf(Stroke(.8f, 1.1f, 1f, 1f, 0f, 1f))),
    CLOSE("Swipe up from the song name", "Closes the lyrics and shows your phone.", listOf(Stroke(.8f, .6f, .5f, 1f, .5f, .7f))),
}

/** A finger going down at [at] seconds and up [time] later. Places are parts of the screen, and a height of 1 is the song name. */
private class Stroke(val at: Float, val time: Float, val x0: Float, val y0: Float, val x1: Float, val y1: Float)
private fun tap(at: Float, x: Float, y: Float) = Stroke(at, .1f, x, y, x, y)

@SuppressLint("ViewConstructor")
private class Stage(context: Context, private val close: () -> Unit) : FrameLayout(context) {
    private var step: Step? = Step.PLAY
    private var praised = false

    // The demo
    private var time = 0f
    private var rest = 0f // seconds to leave the person alone before showing it again
    private var stroke = -1 // the one going on
    private var strokesDone = 0
    private var touching = false

    // The touch, whoever makes it
    private var x0 = 0f
    private var y0 = 0f
    private var y = 0f
    private var moved = false
    private var sideways = false
    private var lastTap = 0L
    private var lastSide = 9
    private var volume0 = 0f
    private val invert = Prefs.invert

    // The stand-in screen
    private var playing = true
    private var volume = .5f
    private var volumeShown = 0f
    private var song = 0
    private var line = 1
    private var scroll = 1f
    private var scrolling = false
    private var lift = 0f
    private var liftTo = 0f
    private var away = 0f
    private var flash = ""
    private var flashAge = 9f
    private var flashSide = 0

    private var topInset = 0
    private var bottomInset = 0
    private var lastFrame = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val heart = context.getDrawable(R.drawable.ic_heart)!!
    private val pause = context.getDrawable(R.drawable.ic_pause)!!
    private val play = context.getDrawable(R.drawable.ic_play)!!

    private val title = text(20f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }
    private val detail = text(15f, WHITE_70)
    private val start = Button(context).apply { text = "Start"; isAllCaps = false; visibility = GONE; setOnClickListener { close() } }
    private val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(18), dp(12), dp(18), dp(12))
        background = GradientDrawable().apply { cornerRadius = context.dp(18); setColor(0x99000000.toInt()); setStroke(dp(1), 0x30ffffff) }
        addView(title); addView(detail); addView(start)
    }
    private val skip = text(15f, Color.WHITE).apply {
        text = "Skip"
        setPadding(dp(18), dp(14), dp(18), dp(14))
        setOnClickListener { close() }
    }
    private val lock = SlideLock(context).apply {
        onHeld = { touched() }
        onChange = { if (step == Step.LOCK || step == Step.UNLOCK) praise() }
    }

    init {
        background = HaloBackground()
        setWillNotDraw(false)
        addView(card, LayoutParams(-1, -2, Gravity.TOP).apply { leftMargin = dp(20); rightMargin = dp(20) })
        addView(lock, LayoutParams(-1, dp(56), Gravity.BOTTOM))
        addView(skip, LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        setOnApplyWindowInsetsListener { _, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            topInset = b.top; bottomInset = b.bottom
            skip.translationY = topInset.toFloat()
            lock.translationY = -bottomInset - context.dp(8)
            i
        }
        begin(Step.PLAY)
    }

    private fun dp(v: Int) = context.dp(v).toInt()
    private fun text(size: Float, color: Int) = TextView(context).apply { textSize = size; setTextColor(color); gravity = Gravity.CENTER }
    private val songY get() = height - bottomInset - context.dp(36)

    private fun begin(s: Step?) {
        step = s
        praised = false
        time = 0f; rest = 0f; stroke = -1; strokesDone = 0
        reset()
        title.text = s?.title?.let(::turned) ?: "That's everything"
        detail.text = s?.detail?.let(::turned) ?: "Play a song, turn the screen off and on, and try it. You can watch this again from settings."
        start.visibility = if (s == null) VISIBLE else GONE
        skip.visibility = if (s == null) GONE else VISIBLE
        lock.isEnabled = s == Step.LOCK || s == Step.UNLOCK
        lock.alpha = if (lock.isEnabled) 1f else .35f
        invalidate()
    }

    /** Puts the stand-in back to how this step starts. */
    private fun reset() {
        playing = true
        line = 1
        scrolling = false
        away = 0f
        liftTo = 0f
        lock.preview(null)
        lock.locked = step == Step.UNLOCK
    }

    private fun praise() {
        if (praised) return
        praised = true
        lock.isEnabled = false
        title.text = "Nice!"
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        postDelayed({ begin(Step.entries.getOrNull(step!!.ordinal + 1)) }, 1100)
    }

    /** The person has the screen now. */
    private fun touched() {
        if (stroke >= 0 && step != Step.LOCK && step != Step.UNLOCK) away = 0f
        stroke = -1; strokesDone = 0; time = 0f; rest = 2.5f
    }

    // Touches

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (step == null || praised) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touched(); touching = true; press(e.x, e.y) }
            MotionEvent.ACTION_MOVE -> drag(e.x, e.y)
            MotionEvent.ACTION_UP -> {
                touching = false
                drag(e.x, e.y)
                when (release(e.x)) {
                    true -> praise()
                    false -> card.animate().translationX(context.dp(8)).setDuration(60).withEndAction {
                        card.animate().translationX(0f).setDuration(250)
                    }
                    null -> {}
                }
            }
            MotionEvent.ACTION_CANCEL -> { touching = false; away = 0f }
        }
        return true
    }

    private fun press(x: Float, y: Float) {
        x0 = x; y0 = y; this.y = y
        moved = false
        volume0 = volume
    }

    private fun drag(x: Float, to: Float) {
        if (!moved && hypot(x - x0, to - y0) > context.dp(12)) { moved = true; sideways = abs(x - x0) > abs(to - y0) }
        if (moved) when (step) {
            Step.VOLUME -> if (onMusic() && !sideways) {
                volume = (volume0 + (y0 - to) / (height * .4f)).coerceIn(0f, 1f)
                volumeShown = 1.4f
            }
            Step.SCROLL -> if (!onMusic()) {
                scrolling = true
                scroll = (scroll + (y - to) / next()).coerceIn(0f, LINES.size - 1f)
            }
            Step.CLOSE -> if (y0 > songY - context.dp(40)) away = ((y0 - to) / height).coerceAtLeast(0f)
            else -> {}
        }
        y = to
    }

    /** Whether that was the step's gesture. Null when it may still become one. */
    private fun release(x: Float): Boolean? {
        val music = onMusic()
        val side = if (x < width / 3f) -1 else if (x > width * 2 / 3f) 1 else 0
        val now = SystemClock.uptimeMillis()
        val second = !moved && now - lastTap < 400 && side == lastSide
        val tap = music && !moved
        if (!moved) { lastTap = if (second) 0 else now; lastSide = side }
        return when (step) {
            Step.PLAY -> tap.also { if (it) { playing = !playing; show(if (playing) "play" else "pause") } }
            Step.LIKE -> if (!tap || side != 0) false else if (!second) null else { show("heart"); true }
            Step.SKIP -> if (!tap || side == 0) false else if (!second) null else { show(if (side > 0) "+10 s" else "\u221210 s", side); true }
            Step.SONG -> (music && moved && sideways && abs(x - x0) > context.dp(60)).also {
                if (it) { song = 1 - song; show(if (x < x0) "Next" else "Previous") }
            }
            Step.VOLUME -> music && moved && !sideways
            Step.SCROLL -> !music && moved
            Step.JUMP -> {
                val i = (scroll + (y0 - focusY()) / next()).roundToInt()
                (!music && !moved && i in LINES.indices && if (invert) y0 > card.y + card.height else y0 < card.y).also { if (it) line = i }
            }
            Step.CLOCK -> (!moved).also { if (it) liftTo = 0f }
            Step.CLOSE -> (away * height > context.dp(60)).also { away = if (it) 1f else 0f }
            else -> false
        }
    }

    private fun show(what: String, side: Int = 0) { flash = what; flashSide = side; flashAge = 0f }

    // The demo

    private fun runDemo(dt: Float) {
        val s = step ?: return
        if (praised || touching) return
        if (rest > 0) { rest -= dt; return }
        if (time == 0f) { reset(); if (s == Step.CLOCK) liftTo = 1f }
        time += dt
        val sliding = s == Step.LOCK || s == Step.UNLOCK
        fun px(q: Float) = q * width
        if (stroke < 0 && strokesDone < s.demo.size && time >= s.demo[strokesDone].at) {
            stroke = strokesDone
            if (!sliding) press(px(s.demo[stroke].x0), fingerAt(s.demo[stroke], s.demo[stroke].y0))
        }
        if (stroke >= 0) {
            val k = s.demo[stroke]
            val q = ((time - k.at) / k.time).coerceIn(0f, 1f)
            val smooth = q * q * (3 - 2 * q)
            fingerX = px(k.x0 + (k.x1 - k.x0) * smooth)
            fingerY = fingerAt(k, k.y0) + (fingerAt(k, k.y1) - fingerAt(k, k.y0)) * smooth
            if (sliding) {
                fingerX = context.dp(36) + (width - 2 * context.dp(36)) * (k.x0 + (k.x1 - k.x0) * smooth)
                lock.preview(k.x0 + (k.x1 - k.x0) * smooth)
            } else drag(fingerX, fingerY)
            if (q >= 1) {
                if (sliding) { lock.locked = k.x1 == 1f; lock.preview(null) } else release(fingerX)
                strokesDone++
                stroke = -1
            }
        }
        val last = s.demo.last()
        if (time > last.at + last.time + 1.8f) { time = 0f; strokesDone = 0 }
    }

    private var fingerX = 0f
    private var fingerY = 0f

    private fun gap() = height * .062f
    /** The way to the next line. */
    private fun next() = if (invert) -gap() else gap()
    private fun onMusic() = (y0 < height / 2f) != invert
    /** Strokes are laid out for the upright screen. Those that start at the song name are the same in both. */
    private fun fingerAt(s: Stroke, y: Float) = if (y == 1f) songY else when {
        !invert || s.y0 == 1f -> height * y
        step == Step.JUMP -> focusY() - 2 * gap()
        else -> height * (1 - y + if (step == Step.SCROLL) .05f else 0f)
    }
    private fun focusY() = height * if (invert) .6f - .12f * lift else .62f - .1f * lift

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        card.translationY = if (invert) maxOf(height * .25f - card.height / 2f, height * .19f) else height * .83f - card.height / 2f
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val nanos = System.nanoTime()
        val dt = if (lastFrame == 0L) 0f else ((nanos - lastFrame) / 1e9f).coerceAtMost(.05f)
        lastFrame = nanos
        runDemo(dt)
        if (step == Step.LOCK || step == Step.UNLOCK) liftTo = if (lock.locked) 1f else 0f
        lift += (liftTo - lift).coerceIn(-dt * 2.5f, dt * .8f)
        if (!scrolling) scroll += (line - scroll) * (1 - exp(-dt * 7))
        flashAge += dt
        volumeShown = (volumeShown - dt).coerceAtLeast(0f)
        lock.shown = 1 - lift
        if (away >= 1) away += dt * 3

        drawProgress(c)
        drawZone(c, nanos)
        c.save()
        c.translate(0f, -away.coerceAtMost(1f) * height * .5f)
        drawScreen(c, (1 - away * 1.6f).coerceIn(0f, 1f))
        c.restore()
        drawFlash(c)
        drawFinger(c)
        if (step != null || flashAge < 1) postInvalidateOnAnimation() else lastFrame = 0L
    }

    private fun drawProgress(c: Canvas) {
        val left = context.dp(20)
        val room = width - left - context.dp(84)
        val n = Step.entries.size
        val y = topInset + context.dp(23)
        val at = step?.ordinal ?: n
        for (i in 0 until n) {
            paint.color = Color.WHITE.faded(if (i < at || (i == at && praised)) .9f else if (i == at) .55f else .2f)
            val x = left + room * i / n
            c.drawRoundRect(x, y, x + room / n - context.dp(4), y + context.dp(3), 9f, 9f, paint)
        }
    }

    /** Lights up the part of the screen where the step happens. */
    private fun drawZone(c: Canvas, nanos: Long) {
        val s = step ?: return
        val glow = .05f + .035f * sin(nanos / 1e9 % (2 * PI) * 3).toFloat()
        paint.color = Prefs.theme.accent.faded(glow)
        val m = context.dp(12)
        val r = context.dp(22)
        // The music half, and the space for the lyrics between the middle and the card
        val a = if (invert) height * .51f else topInset + context.dp(48)
        val b = if (invert) songY - context.dp(32) else height * .49f
        val c0 = if (invert) card.y + card.height + m else height * .51f
        val c1 = if (invert) height * .49f else card.y - m
        fun zone(x0: Float, y0: Float, x1: Float, y1: Float) { rect.set(x0, y0, x1, y1); c.drawRoundRect(rect, r, r, paint) }
        when (s) {
            Step.SKIP -> { zone(m, a, width / 3f, b); zone(width * 2 / 3f, a, width - m, b) }
            Step.LIKE -> zone(width / 3f, a, width * 2 / 3f, b)
            Step.PLAY, Step.SONG, Step.VOLUME -> zone(m, a, width - m, b)
            Step.SCROLL, Step.JUMP -> zone(m, c0, width - m, c1)
            Step.CLOCK -> zone(m, minOf(a, c0), width - m, maxOf(b, c1))
            Step.LOCK, Step.UNLOCK, Step.CLOSE -> zone(m, songY - context.dp(26), width - m, songY + context.dp(26))
        }
    }

    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private fun drawScreen(c: Canvas, alpha: Float) {
        if (alpha <= 0) return
        val mid = width / 2f
        // Album art
        val art = minOf(width * .56f, height * .28f)
        val artTop = height * if (invert) .54f + .04f * lift else .19f - .04f * lift
        rect.set(mid - art / 2, artTop, mid + art / 2, artTop + art)
        paint.color = Prefs.theme.glow.faded(.16f * alpha)
        c.drawRoundRect(rect, context.dp(16), context.dp(16), paint)
        // Clock
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.DEFAULT
        paint.textSize = sp(64f)
        paint.color = Color.WHITE.faded(alpha * (1 - lift * 1.25f))
        c.drawText("10:24", mid, height * if (invert) .165f - .1f * lift else .21f - .14f * lift, paint)
        // Volume
        if (volumeShown > 0) {
            val w = context.dp(200)
            val y = height * if (invert) .84f else .245f
            val a = alpha * volumeShown.coerceAtMost(.4f) / .4f
            paint.color = Color.WHITE.faded(.25f * a)
            c.drawRoundRect(mid - w / 2, y, mid + w / 2, y + context.dp(4), 9f, 9f, paint)
            paint.color = Prefs.theme.accent.faded(a)
            c.drawRoundRect(mid - w / 2, y, mid - w / 2 + w * volume, y + context.dp(4), 9f, 9f, paint)
        }
        // Lyrics
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textSize = minOf(sp(22f), width * .06f)
        LINES.forEachIndexed { i, text ->
            val y = focusY() + (i - scroll) * next()
            val half = height * if (invert) .68f - .08f * lift else .5f - .1f * lift
            val edge = (if (invert) minOf(half - y, y - card.y - card.height) else minOf(y - half, card.y - y)) / (height * .05f)
            val strength = if (i == line) 1f else if (i < line && !scrolling) .12f else .42f
            paint.color = Color.WHITE.faded(alpha * strength * edge.coerceIn(0f, 1f))
            c.drawText(text, width * .08f, y + paint.textSize * .35f, paint)
        }
        // Song
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.DEFAULT
        paint.textSize = sp(15f)
        val hidden = step == Step.LOCK || step == Step.UNLOCK
        paint.color = Color.WHITE.faded(alpha * if (hidden) 0f else .7f)
        c.drawText(SONGS[song], mid, songY + paint.textSize * .35f, paint)
    }

    private fun drawFlash(c: Canvas) {
        if (flashAge > 1) return
        val a = (if (flashAge < .65f) 1f else (1 - flashAge) / .35f).coerceIn(0f, 1f)
        val x = width * (.5f + .33f * flashSide)
        val y = height * if (invert) .72f else .34f
        val picture = when (flash) { "heart" -> heart; "pause" -> pause; "play" -> play; else -> null }
        if (picture != null) {
            val w = context.dp(44) * (.8f + .2f * (flashAge / .15f).coerceAtMost(1f))
            val h = if (flash == "heart") w * 19 / 22 else w
            picture.setBounds((x - w).toInt(), (y - h).toInt(), (x + w).toInt(), (y + h).toInt())
            picture.alpha = (a * 255).toInt()
            picture.draw(c)
        } else {
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textSize = sp(26f)
            paint.color = Color.WHITE.faded(a)
            c.drawText(flash, x, y, paint)
        }
    }

    /** The demo's fingertip: it comes in before a touch, presses, and leaves again. */
    private fun drawFinger(c: Canvas) {
        val s = step ?: return
        if (praised || touching || rest > 0) return
        val next = s.demo.getOrNull(if (stroke >= 0) stroke else strokesDone)
        val down = stroke >= 0
        var a = 1f
        if (!down) {
            val since = s.demo.getOrNull(strokesDone - 1)?.let { time - it.at - it.time } ?: 9f
            val until = next?.let { it.at - time } ?: 9f
            a = maxOf(1 - since / .35f, 1 - until / .4f).coerceIn(0f, 1f)
            if (until < .4f && since > .15f && next != null) {
                val slide = s == Step.LOCK || s == Step.UNLOCK
                fingerX = if (slide) context.dp(36) + (width - 2 * context.dp(36)) * next.x0 else next.x0 * width
                fingerY = fingerAt(next, next.y0)
            }
        }
        if (a <= 0) return
        val r = context.dp(if (down) 22 else 28)
        paint.color = Color.WHITE.faded(a * if (down) .45f else .22f)
        c.drawCircle(fingerX, fingerY, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(2)
        paint.color = Color.WHITE.faded(a * .8f)
        c.drawCircle(fingerX, fingerY, r, paint)
        paint.style = Paint.Style.FILL
    }

    private companion object {
        val LINES = listOf("This is where lyrics go", "The word being sung glows", "Then it turns to dust", "And the next line comes",
            "Look ahead when you like", "Or go back to the start", "Until the song is over")
        val SONGS = listOf("Your song · Your artist", "Another song · Another artist")
    }
}
