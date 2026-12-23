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

/**
 * A gradient of [a] and [b] over [base], or just [base] when [solid]. Words glow and dissolve in [accent] and [glow],
 * so [glow] has to stand out from the background.
 */
class Theme(
    val name: String, val a: Int, val b: Int, val base: Int, val accent: Int,
    val glow: Int = b, val solid: Boolean = false,
    /** Its colours are only a start, and [Dynamic] has the real ones. */
    val dynamic: Boolean = false,
)

private fun theme(name: String, a: Long, b: Long, base: Long, accent: Long, glow: Long = b) =
    Theme(name, a.toInt(), b.toInt(), base.toInt(), accent.toInt(), glow.toInt())

private fun solid(name: String, color: Long, glow: Long, accent: Long) =
    Theme(name, color.toInt(), color.toInt(), color.toInt(), accent.toInt(), glow.toInt(), solid = true)

/** The chosen one is saved by its place in this list, so only add to the end. */
val THEMES = listOf(
    theme("Aurora", 0xff5b2be0, 0xffe0398f, 0xff140a2e, 0xffffd6f3),
    theme("Ember", 0xffff6a00, 0xffc3002f, 0xff1d0606, 0xffffe0b3, 0xffffb347),
    theme("Lagoon", 0xff00b3a4, 0xff2a5bd7, 0xff04141f, 0xffc8fff6),
    theme("Citrus", 0xffe8c547, 0xff3fb36b, 0xff0d1a0c, 0xfffbffc8),
    theme("Dusk", 0xffff7eb3, 0xff6a4cff, 0xff120a24, 0xffffe3f1, 0xffc4b0ff),
    theme("Frost", 0xff7fd3ff, 0xffb9a6ff, 0xff0a1020, 0xffeaf7ff),
    theme("Neon", 0xff00ff9d, 0xffff00c8, 0xff05010c, 0xffb6ffe5),
    theme("Mono", 0xff3a3a3a, 0xff1b1b1b, 0xff050505, 0xffffffff, 0xffb0b0b0),
    theme("Sunset", 0xffff9a3c, 0xffd6336c, 0xff1f0a1c, 0xffffe8c7, 0xffff8fa3),
    theme("Ocean", 0xff0077b6, 0xff00b4d8, 0xff03122b, 0xffcaf0f8),
    theme("Forest", 0xff2d6a4f, 0xff95a13c, 0xff07150e, 0xffe3f9c8),
    theme("Grape", 0xff7b2cbf, 0xff3c1f8f, 0xff10061f, 0xffe8d3ff, 0xffb07cff),
    solid("Black", 0xff000000, 0xff8a5cff, 0xfff1e8ff),
    solid("Charcoal", 0xff1f2125, 0xff6ea8fe, 0xffe6f0ff),
    solid("Navy", 0xff0b1f3f, 0xff3d8bff, 0xffd9e8ff),
    solid("Teal", 0xff0b3b3c, 0xff1fc7b6, 0xffd2fff8),
    solid("Green", 0xff12331f, 0xff4fc26b, 0xffdcffe0),
    solid("Plum", 0xff35133f, 0xffd353e0, 0xffffdcff),
    solid("Wine", 0xff470f20, 0xffff5277, 0xffffdce3),
    solid("Brown", 0xff3a2417, 0xffff9d4d, 0xffffe9d3),
    Theme("Dynamic", 0xff3f5bd8.toInt(), 0xffb0459a.toInt(), 0xff0b0d20.toInt(), 0xffe6ebff.toInt(), 0xffff9fe0.toInt(), dynamic = true),
)

/** What the wake screen can do, one tip for each song. */
enum class Tip(private val upright: String) {
    PLAY("Tap the top half to pause or play"),
    CLOCK("When the clock has faded, tap once to bring it back"),
    SONG("Swipe sideways in the top half to change the song"),
    LIKE("Double tap the top half to like the song"),
    SKIP("Double tap the top left or right to jump 10 seconds"),
    VOLUME("Swipe up or down in the top half for the volume"),
    JUMP("Tap a lyric to jump to it"),
    SCROLL("Swipe the lyrics to look around"),
    LOCK("Slide the lock to the right so taps can't pause or jump"),
    CLOSE("Swipe up from the song name to close this screen");

    val text get() = turned(upright)
}

/** Words for the upright layout, made to fit the inverted one when that is on. */
fun turned(s: String) = if (Prefs.invert) s.replace("the top", "the bottom").replace("lyrics move up", "lyrics move down") else s

object Prefs {
    private lateinit var p: SharedPreferences
    fun init(c: Context) { p = c.getSharedPreferences("halo", Context.MODE_PRIVATE) }

    private fun put(f: SharedPreferences.Editor.() -> Unit) {
        p.edit().apply(f).apply()
        Playback.changed()
    }

    private val AUTOMATIC = THEMES.indexOfFirst { it.dynamic }
    var themeIndex: Int
        get() = p.getInt("theme", AUTOMATIC).coerceIn(THEMES.indices)
        set(v) = put { putInt("theme", v); if (v != AUTOMATIC) putInt("chosenTheme", v) }
    /** The background that follows the album cover. Turning it off brings back the one chosen before. */
    var automatic: Boolean
        get() = themeIndex == AUTOMATIC
        set(v) { if (v != automatic) themeIndex = if (v) AUTOMATIC else p.getInt("chosenTheme", 0).coerceIn(0, AUTOMATIC - 1) }
    val theme get() = THEMES[themeIndex].let { if (it.dynamic) Dynamic.theme else it }
    var textSize: Int // sp
        get() = p.getInt("size", 30)
        set(v) = put { putInt("size", v) }
    /** The circle for songs without lyrics is drawn as whole wavy lines instead of separate arcs. */
    var ringLines: Boolean
        get() = p.getBoolean("ringLines", true)
        set(v) = put { putBoolean("ringLines", v) }
    /** Without lyrics every song gets the ring. Change it with [Playback.showLyrics]. */
    var showLyrics: Boolean
        get() = p.getBoolean("showLyrics", true)
        set(v) { p.edit().putBoolean("showLyrics", v).apply() }
    /** The closed lock on the wake screen ignores every touch but its own. Otherwise swipes and double taps still work. */
    var extremeLock: Boolean
        get() = p.getBoolean("extremeLock", false)
        set(v) = put { putBoolean("extremeLock", v) }
    /** The album art, clock and controls are at the bottom, and the lyrics come down from the top. */
    var invert: Boolean
        get() = p.getBoolean("invert", false)
        set(v) = put { putBoolean("invert", v) }
    /** Calm mode: nothing moves by itself on the wake screen. */
    var still: Boolean
        get() = p.getBoolean("still", false)
        set(v) = put { putBoolean("still", v) }
    var floating: Boolean
        get() = p.getBoolean("floating", false)
        set(v) = put { putBoolean("floating", v) }
    var clockIndex: Int
        get() = p.getInt("clock", 0).coerceIn(CLOCKS.indices)
        set(v) = put { putInt("clock", v) }
    val clock get() = CLOCKS[clockIndex]
    /** Songs that still get a tip on the wake screen. Tips turn themselves off when it reaches 0. */
    var tipsLeft: Int
        get() = p.getInt("tipsLeft", TIP_SONGS)
        set(v) = put { putInt("tipsLeft", v) }
    fun nextTip(): Tip {
        val i = p.getInt("tip", 0)
        p.edit().putInt("tip", i + 1).putInt("tipsLeft", tipsLeft - 1).apply()
        return Tip.entries[i % Tip.entries.size]
    }
    const val TIP_SONGS = 10
    var tutorialSeen: Boolean
        get() = p.getBoolean("tutorialSeen", false)
        set(v) { p.edit().putBoolean("tutorialSeen", v).apply() }
    var lockOffered: Boolean
        get() = p.getBoolean("lockOffered", false)
        set(v) { p.edit().putBoolean("lockOffered", v).apply() }
    var backgroundOffered: Boolean
        get() = p.getBoolean("backgroundOffered", false)
        set(v) { p.edit().putBoolean("backgroundOffered", v).apply() }
    /** Seconds the lyrics run ahead of the player. */
    var offset: Float
        get() = p.getFloat("offset", 0f)
        set(v) = put { putFloat("offset", v) }
    var floatingY: Int
        get() = p.getInt("floatingY", 200)
        set(v) { p.edit().putInt("floatingY", v).apply() }
}
