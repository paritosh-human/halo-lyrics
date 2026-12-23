package com.halolyrics.app

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView

/**
 * Lyrics that take over the screen when the phone wakes during a song. It stays through a fingerprint or face unlock,
 * which often happens in the same press. Swipe up, or go back, for the normal lock screen or the phone.
 */
class LockActivity : Activity() {
    private lateinit var song: TextView
    private val background = HaloBackground(showArt = true)
    private val onChange: () -> Unit = {
        background.invalidateSelf()
        song.text = Playback.song?.let { listOf(it.title, it.artist).filter(String::isNotBlank).joinToString(" · ") }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        song = label(15f, WHITE_70)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = this@LockActivity.background
            addView(TextClock(context).apply {
                format12Hour = "h:mm"; format24Hour = "H:mm"
                textSize = 56f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(32).toInt() })
            addView(song)
            addView(LyricsView(context), LinearLayout.LayoutParams(-1, 0, 1f))
            addView(label(13f, WHITE_70).apply { text = "Swipe up to close" })
            setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom + dp(12).toInt()); i
            }
        }
        var downY = 0f
        root.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) downY = e.y
            if (e.actionMasked == MotionEvent.ACTION_UP && downY - e.y > dp(80)) finish()
            true
        }
        setContentView(root)
        Playback.listen(onChange)
        onChange()
    }

    override fun onResume() {
        super.onResume()
        if (!Playback.playing) finish()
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
        Playback.unlisten(onChange)
        super.onDestroy()
    }

    private fun label(size: Float, color: Int) = TextView(this).apply {
        textSize = size; setTextColor(color); gravity = Gravity.CENTER; maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(dp(24).toInt(), dp(4).toInt(), dp(24).toInt(), dp(4).toInt())
    }
}
