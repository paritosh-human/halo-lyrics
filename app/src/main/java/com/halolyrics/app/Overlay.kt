package com.halolyrics.app

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.abs

/** The floating window. Drag to move it, tap to open the app. It hides in the app itself and a while after a pause. */
class Overlay(service: Service) {
    private val context: Context = service
        .createDisplayContext(service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
        .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    private val windows = context.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val hideLater = Runnable { hide() }
    private var view: FrameLayout? = null
    private val background = HaloBackground(corner = context.dp(22), alpha = 235)

    fun sync() {
        background.invalidateSelf()
        val wanted = Prefs.floating && !appVisible && Playback.song != null &&
            Settings.canDrawOverlays(context) && !MediaListener.locked(context)
        main.removeCallbacks(hideLater)
        when {
            !wanted -> hide()
            Playback.playing -> show()
            view != null -> main.postDelayed(hideLater, 15_000)
        }
    }

    fun hide() {
        main.removeCallbacks(hideLater)
        view?.let { runCatching { windows.removeView(it) } }
        view = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun show() {
        if (view != null) return
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, context.dp(150).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP; y = Prefs.floatingY; horizontalMargin = .02f }
        val panel = FrameLayout(context).apply {
            background = this@Overlay.background
            clipToOutline = true
            addView(LyricsView(context, scale = .7f))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_close)
                contentDescription = "Close floating lyrics"
                imageAlpha = 170
                val p = context.dp(12).toInt()
                setPadding(p, p, p, p)
                setOnClickListener { Prefs.floating = false }
            }, FrameLayout.LayoutParams(context.dp(48).toInt(), context.dp(48).toInt(), Gravity.TOP or Gravity.END))
        }
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downY = 0f
        var startY = 0
        var dragging = false
        panel.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downY = e.rawY; startY = params.y; dragging = false }
                MotionEvent.ACTION_MOVE -> {
                    val moved = e.rawY - downY
                    if (abs(moved) > slop) dragging = true
                    if (dragging) {
                        val limit = windows.currentWindowMetrics.bounds.height() - v.height
                        params.y = (startY + moved).toInt().coerceIn(0, limit.coerceAtLeast(0))
                        windows.updateViewLayout(v, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (dragging) Prefs.floatingY = params.y else
                    context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            true
        }
        windows.addView(panel, params)
        view = panel
    }

    companion object {
        /** How many of the app's own screens are showing. */
        private var screens = 0
        val appVisible get() = screens > 0
        fun screenShown() { screens++; Playback.changed() }
        fun screenHidden() { screens--; Playback.changed() }
    }
}

fun Context.dp(v: Int) = v * resources.displayMetrics.density
val WHITE_70 = Color.argb(178, 255, 255, 255)
