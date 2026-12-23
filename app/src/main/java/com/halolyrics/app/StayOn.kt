package com.halolyrics.app

import android.os.Handler
import android.os.Looper
import android.view.Window
import android.view.WindowManager

/**
 * Keeps the screen on in front of [window] while music plays, and for a while after a pause so that a forgotten phone can
 * still go to sleep. The power button always works.
 */
class StayOn(private val window: Window) {
    private val main = Handler(Looper.getMainLooper())
    private val letGo = Runnable { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    private var playing: Boolean? = null

    fun update() {
        val now = Playback.playing
        if (now == playing) return
        val before = playing
        playing = now
        main.removeCallbacks(letGo)
        if (now) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else if (before == true) main.postDelayed(letGo, AFTER_PAUSE)
    }

    fun stop() = main.removeCallbacks(letGo)

    companion object { const val AFTER_PAUSE = 10 * 60_000L }
}
