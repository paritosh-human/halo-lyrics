package com.halolyrics.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences

class HaloApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Lrclib.init(this)
    }
}

class Theme(val name: String, val a: Int, val b: Int, val base: Int, val accent: Int)

private fun theme(name: String, a: Long, b: Long, base: Long, accent: Long) =
    Theme(name, a.toInt(), b.toInt(), base.toInt(), accent.toInt())

val THEMES = listOf(
    theme("Aurora", 0xff5b2be0, 0xffe0398f, 0xff140a2e, 0xffffd6f3),
    theme("Ember", 0xffff6a00, 0xffc3002f, 0xff1d0606, 0xffffe0b3),
    theme("Lagoon", 0xff00b3a4, 0xff2a5bd7, 0xff04141f, 0xffc8fff6),
    theme("Citrus", 0xffe8c547, 0xff3fb36b, 0xff0d1a0c, 0xfffbffc8),
    theme("Dusk", 0xffff7eb3, 0xff6a4cff, 0xff120a24, 0xffffe3f1),
    theme("Frost", 0xff7fd3ff, 0xffb9a6ff, 0xff0a1020, 0xffeaf7ff),
    theme("Neon", 0xff00ff9d, 0xffff00c8, 0xff05010c, 0xffb6ffe5),
    theme("Mono", 0xff3a3a3a, 0xff1b1b1b, 0xff050505, 0xffffffff),
)

object Prefs {
    private lateinit var p: SharedPreferences
    fun init(c: Context) { p = c.getSharedPreferences("halo", Context.MODE_PRIVATE) }

    private fun put(f: SharedPreferences.Editor.() -> Unit) {
        p.edit().apply(f).apply()
        Playback.changed()
    }

    var themeIndex: Int
        get() = p.getInt("theme", 0).coerceIn(THEMES.indices)
        set(v) = put { putInt("theme", v) }
    val theme get() = THEMES[themeIndex]
    var textSize: Int // sp
        get() = p.getInt("size", 30)
        set(v) = put { putInt("size", v) }
    var centered: Boolean
        get() = p.getBoolean("centered", false)
        set(v) = put { putBoolean("centered", v) }
    var floating: Boolean
        get() = p.getBoolean("floating", false)
        set(v) = put { putBoolean("floating", v) }
    var lockScreen: Boolean
        get() = p.getBoolean("lock", false)
        set(v) = put { putBoolean("lock", v) }
    var lockOffered: Boolean
        get() = p.getBoolean("lockOffered", false)
        set(v) { p.edit().putBoolean("lockOffered", v).apply() }
    /** Seconds the lyrics run ahead of the player. */
    var offset: Float
        get() = p.getFloat("offset", 0f)
        set(v) = put { putFloat("offset", v) }
    var floatingY: Int
        get() = p.getInt("floatingY", 200)
        set(v) { p.edit().putInt("floatingY", v).apply() }
}
