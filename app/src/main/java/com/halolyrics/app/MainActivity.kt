package com.halolyrics.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var title: Marquee
    private lateinit var artist: Marquee
    private lateinit var message: TextView
    private lateinit var action: Button
    private lateinit var demo: Button
    private lateinit var center: LinearLayout
    private lateinit var lyrics: LyricsView
    private lateinit var play: ImageView
    private lateinit var offset: TextView
    private val background = HaloBackground(showArt = true)
    private val onChange: () -> Unit = { render() }
    private val stayOn by lazy { StayOn(window) }
    /** A switch that is waiting for the "display over other apps" permission. */
    private var pending: (() -> Unit)? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = this@MainActivity.background
            setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom); i
            }
        }
        title = Marquee(this, 17f, Color.WHITE, bold = true)
        artist = Marquee(this, 13f, WHITE_70)
        root.addView(row().apply {
            setPadding(px(20), px(8), px(8), px(8))
            addView(column().apply { addView(title, LinearLayout.LayoutParams(-1, -2)); addView(artist, LinearLayout.LayoutParams(-1, -2)) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(icon(R.drawable.ic_search, "Find other lyrics") { searchDialog() })
            addView(icon(R.drawable.ic_tune, "Settings") { settingsDialog() })
        })
        root.addView(label(13f, Color.WHITE).apply {
            text = "Watch the tutorial"
            gravity = Gravity.CENTER
            minHeight = px(40)
            background = InsetDrawable(GradientDrawable().apply { cornerRadius = dp(15); setColor(0x26ffffff) }, 0, px(5), 0, px(5))
            setPadding(px(14), 0, px(14), 0)
            setOnClickListener { watchTutorial() }
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(20) })

        message = label(17f, Color.WHITE).apply { gravity = Gravity.CENTER; maxLines = 8 }
        action = button("")
        demo = button("Try the demo").apply { setOnClickListener { Playback.startDemo() } }
        center = column().apply {
            gravity = Gravity.CENTER
            setPadding(px(32), 0, px(32), px(12))
            addView(message)
            addView(action, wrap(12)); addView(demo, wrap(8))
        }
        root.addView(FrameLayout(this).apply {
            lyrics = LyricsView(context, interactive = true)
            addView(lyrics)
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> aim() }
            addView(center, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(-1, 0, 1f))

        play = icon(R.drawable.ic_play, "Play or pause") { Playback.togglePlay() }
        offset = label(12f, WHITE_70).apply { gravity = Gravity.CENTER; minWidth = px(64) }
        root.addView(row().apply {
            gravity = Gravity.CENTER
            setPadding(0, px(8), 0, px(12))
            addView(nudge("−", "Lyrics later", -.25f)); addView(offset)
            addView(icon(R.drawable.ic_prev, "Previous") { Playback.previous() })
            addView(play)
            addView(icon(R.drawable.ic_next, "Next") { Playback.next() })
            addView(View(context), LinearLayout.LayoutParams(px(64), 1))
            addView(nudge("+", "Lyrics earlier", .25f))
        })
        setContentView(root)
        if (state == null && !Prefs.tutorialSeen) showTutorial()
    }

    /** Asking for the tutorial also brings back the tips for the next songs. */
    private fun watchTutorial() {
        Prefs.tipsLeft = Prefs.TIP_SONGS
        showTutorial()
    }

    private fun showTutorial() = startActivity(Intent(this, TutorialActivity::class.java))

    override fun onStart() {
        super.onStart()
        Playback.listen(onChange)
        Overlay.screenShown()
    }

    override fun onResume() {
        super.onResume()
        if (Settings.canDrawOverlays(this)) pending?.invoke()
        pending = null
        render()
        MediaListener.wake(this)
        if (!Prefs.tutorialSeen) return // that comes first
        offerLockScreen()
        offerBackground()
    }

    override fun onStop() {
        Playback.unlisten(onChange)
        Overlay.screenHidden()
        super.onStop()
    }

    /** Keeps inverted lyrics clear of the album art below them. */
    private fun aim() {
        val frame = lyrics.parent as View
        val root = frame.parent as View
        lyrics.floor = if (Prefs.invert && root.height > 0) background.artEdge(root.width, root.height) - frame.top else Float.NaN
    }

    private fun render() {
        background.invalidateSelf()
        aim()
        val s = Playback.song
        title.text = s?.title ?: getString(R.string.app_name)
        artist.text = listOfNotNull(
            s?.artist?.ifBlank { null },
            if (Playback.lyrics?.synced == false) "lyrics have no timing" else null,
        ).joinToString(" · ")
        play.setImageResource(if (Playback.playing) R.drawable.ic_pause else R.drawable.ic_play)
        offset.text = "%+.2f s".format(Prefs.offset)
        stayOn.update()

        fun say(text: String, button: String? = null, onClick: () -> Unit = {}) {
            message.text = text
            action.text = button
            action.visibility = if (button == null) View.GONE else View.VISIBLE
            action.setOnClickListener { onClick() }
        }
        val words = if (Playback.lyrics == null && !Playback.settling) View.VISIBLE else View.GONE
        if (words != center.visibility) {
            center.visibility = words
            center.alpha = 0f
            center.animate().alpha(1f).setDuration(500)
        }
        demo.visibility = if (s == null) View.VISIBLE else View.GONE
        // Songs without lyrics get the ring, so the words move below it.
        center.gravity = if (s == null) Gravity.CENTER else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        message.textSize = if (s == null) 17f else 14f
        when {
            !MediaListener.allowed(this) -> say(
                "To follow the song in your music app, Halo Lyrics needs notification access. " +
                    "It only uses it to see what's playing, and sends the song's name to lrclib.net to find the lyrics.",
                "Allow access") { openAccessSettings() }
            else -> when (Playback.status) {
                Playback.Status.IDLE -> say("Play a song in your music app and its lyrics appear here.")
                Playback.Status.SEARCHING -> say("Finding lyrics…")
                Playback.Status.INSTRUMENTAL -> say("♪ Instrumental ♪")
                Playback.Status.NOT_FOUND -> say("No lyrics found for this song.", "Search by hand") { searchDialog() }
                Playback.Status.OFFLINE -> say("Couldn't reach the lyrics service.", "Try again") { Playback.retry() }
                Playback.Status.READY -> say("")
                Playback.Status.OFF -> say("Lyrics are off.", "Show lyrics") { Playback.showLyrics(true) }
            }
        }
    }

    private fun openAccessSettings() {
        val me = ComponentName(this, MediaListener::class.java).flattenToString()
        runCatching {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me))
        }.onFailure { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
    }

    /** Both the floating window and the lock-screen view need "display over other apps". */
    private fun withOverlayPermission(turnOn: () -> Unit) {
        if (Settings.canDrawOverlays(this)) return turnOn()
        pending = turnOn
        toast("Allow Halo Lyrics to display over other apps, then come back.")
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }

    /** The wake screen is always on, but it needs a permission. This asks once, and then settings has a button for it. */
    private fun offerLockScreen() {
        if (Prefs.lockOffered || Settings.canDrawOverlays(this) || !MediaListener.allowed(this)) return
        Prefs.lockOffered = true
        darkDialog().setTitle("Lyrics when the screen turns on")
            .setMessage("While music plays, waking your phone opens straight to your lyrics. For that, Android needs you to let Halo Lyrics display over other apps.")
            .setNegativeButton("Not now", null)
            .setPositiveButton("Allow") { _, _ -> withOverlayPermission {} }
            .show()
    }

    /** Also asked once, on a later visit than the offer above. */
    private fun offerBackground() {
        if (Prefs.backgroundOffered || !Settings.canDrawOverlays(this) || unrestricted() || !MediaListener.allowed(this)) return
        Prefs.backgroundOffered = true
        askUnrestricted()
    }

    private fun settingsDialog() {
        var dialog: AlertDialog? = null
        fun toggle(text: String, on: Boolean, change: (Boolean) -> Unit) = Switch(this).apply {
            this.text = text; isChecked = on; textSize = 16f; minHeight = px(52)
            setOnCheckedChangeListener { _, v -> change(v) }
        }
        fun permitted(change: (Boolean) -> Unit): (Boolean) -> Unit = { v ->
            if (v && !Settings.canDrawOverlays(this)) { dialog?.dismiss(); withOverlayPermission { change(true) } } else change(v)
        }
        val swatches = mutableListOf<View>()
        var automatic: Switch? = null
        fun paint() = swatches.forEach { v ->
            val i = v.tag as Int
            val t = THEMES[i]
            v.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(t.a, t.b)).apply {
                cornerRadius = dp(12)
                if (i == Prefs.themeIndex) setStroke(px(3), Color.WHITE) else setStroke(px(1), 0x40ffffff)
            }
        }
        fun palette(solid: Boolean) = GridLayout(this).apply {
            columnCount = 6
            THEMES.forEachIndexed { i, t ->
                if (t.solid != solid || t.dynamic) return@forEachIndexed
                addView(View(context).apply {
                    tag = i
                    contentDescription = t.name
                    setOnClickListener { Prefs.themeIndex = i; automatic?.isChecked = false; paint() }
                    swatches += this
                }, GridLayout.LayoutParams().apply { width = px(38); height = px(38); setMargins(0, px(6), px(8), px(2)) })
            }
        }
        val faces = mutableListOf<View>()
        fun paintFaces() = faces.forEachIndexed { i, v ->
            v.background = GradientDrawable().apply {
                cornerRadius = dp(12); setColor(0x18ffffff)
                if (i == Prefs.clockIndex) setStroke(px(2), Color.WHITE)
            }
        }
        val clocks = GridLayout(this).apply {
            columnCount = 4
            CLOCKS.forEachIndexed { i, clock ->
                val face = if (clock.hidden) label(13f, WHITE_70).apply { text = clock.name }
                    else TextClock(context).apply { clock.applyTo(this, .17f); setTextColor(Color.WHITE) }
                addView(face.apply {
                    gravity = Gravity.CENTER
                    contentDescription = "Clock: ${clock.name}"
                    setOnClickListener { Prefs.clockIndex = i; paintFaces() }
                    faces += this
                }, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, GridLayout.TOP), GridLayout.spec(GridLayout.UNDEFINED)).apply {
                    width = px(58); height = px(58); setMargins(0, px(6), px(8), px(2))
                })
            }
        }
        fun choice(names: List<String>, chosen: Int, pick: (Int) -> Unit) = RadioGroup(this).apply {
            orientation = LinearLayout.HORIZONTAL
            names.forEachIndexed { i, name ->
                addView(RadioButton(context).apply {
                    id = View.generateViewId()
                    text = name; textSize = 16f; minHeight = px(48); setPadding(px(4), 0, px(20), 0)
                    isChecked = i == chosen
                    setOnClickListener { pick(i) }
                })
            }
        }
        val body = column().apply {
            setPadding(px(24), px(8), px(24), px(8))
            addView(toggle("Floating window", Prefs.floating, permitted { Prefs.floating = it }))
            if (!Settings.canDrawOverlays(context)) addView(button("Allow lyrics when the screen turns on").apply {
                setOnClickListener { dialog?.dismiss(); withOverlayPermission {} }
            }, wrap(4))
            addView(label(14f, WHITE_70).apply { text = "Clock on the wake screen" })
            addView(clocks)
            addView(toggle("Invert", Prefs.invert) { Prefs.invert = it })
            addView(toggle("Calm mode", Prefs.still) { Prefs.still = it })
            addView(toggle("Extreme lock mode", Prefs.extremeLock) { Prefs.extremeLock = it })
            addView(label(14f, WHITE_70).apply { maxLines = 2; text = "When locked, ignores every touch except unlocking. Off keeps basic controls." })
            addView(button("Watch the tutorial").apply { setOnClickListener { dialog?.dismiss(); watchTutorial() } }, wrap(0))
            addView(label(14f, WHITE_70).apply { text = "Text size" })
            addView(SeekBar(context).apply {
                min = 18; max = 48; progress = Prefs.textSize
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(b: SeekBar, v: Int, user: Boolean) { if (user) Prefs.textSize = v }
                    override fun onStartTrackingTouch(b: SeekBar) {}
                    override fun onStopTrackingTouch(b: SeekBar) {}
                })
            }, LinearLayout.LayoutParams(-1, px(48)))
            addView(toggle("Show lyrics", Prefs.showLyrics) { Playback.showLyrics(it) })
            addView(label(14f, WHITE_70).apply { text = "Songs without lyrics" })
            addView(choice(listOf("Lines", "Arcs"), if (Prefs.ringLines) 0 else 1) { Prefs.ringLines = it == 0 })
            addView(toggle("Automatic background", Prefs.automatic) { Prefs.automatic = it; paint() }.also { automatic = it })
            addView(label(14f, WHITE_70).apply { text = "Background: gradients" })
            addView(palette(solid = false))
            addView(label(14f, WHITE_70).apply { text = "Background: solid colours"; setPadding(0, px(12), 0, 0) })
            addView(palette(solid = true))
            if (!unrestricted()) addView(button("Let it run in the background").apply {
                setOnClickListener { dialog?.dismiss(); askUnrestricted() }
            }, wrap(16))
        }
        dialog = darkDialog().setTitle("Settings").setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("Done", null).show()
        paint()
        paintFaces()
        dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND) // so the new background shows
    }

    /** Without battery optimisation, a sleeping phone still lets the app look up the next song's lyrics. */
    private fun unrestricted() = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    @SuppressLint("BatteryLife")
    private fun askUnrestricted() {
        runCatching {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }.onFailure { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }

    private fun searchDialog() {
        val s = Playback.song ?: return toast("Play a song first.")
        fun field(hint: String, value: String) = EditText(this).apply { this.hint = hint; setText(value); isSingleLine = true }
        val t = field("Song", Matcher.title(s.title, s.artist))
        val a = field("Artist", Matcher.artist(s.artist))
        darkDialog().setTitle("Find lyrics")
            .setView(column().apply { setPadding(px(24), px(8), px(24), 0); addView(t); addView(a) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Search") { _, _ ->
                Playback.search(t.text.toString().trim(), a.text.toString().trim()) { found ->
                    if (isFinishing || isDestroyed) return@search
                    when {
                        found == null -> toast("Couldn't reach the lyrics service.")
                        found.isEmpty() -> toast("No matches.")
                        Playback.song != s -> toast("The song changed. Search again.")
                        else -> resultsDialog(s, found)
                    }
                }
            }.show()
    }

    private fun resultsDialog(s: Song, found: List<Match>) {
        val names = found.map {
            val d = it.duration.toInt()
            val kind = if (it.wordSync != null) "word timing" else if (it.synced != null) "line timing" else "no timing"
            "${it.title} · ${it.artist}\n${it.album} · ${d / 60}:${"%02d".format(d % 60)} · $kind"
        }
        darkDialog().setTitle("Pick the right one")
            .setItems(names.toTypedArray()) { _, i -> if (Playback.song == s) Playback.use(found[i]) }
            .setNegativeButton("Cancel", null).show()
    }

    // Small view helpers

    private fun px(v: Int) = dp(v).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun darkDialog() = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun wrap(top: Int) = LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(top) }
    private fun button(s: String) = Button(this).apply { text = s; isAllCaps = false }
    private fun label(size: Float, color: Int) = TextView(this).apply {
        textSize = size; setTextColor(color); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    private fun icon(res: Int, name: String, click: () -> Unit) = ImageView(this).apply {
        setImageResource(res); contentDescription = name
        setPadding(px(12), px(12), px(12), px(12))
        layoutParams = LinearLayout.LayoutParams(px(52), px(52))
        setOnClickListener { click() }
    }
    private fun nudge(s: String, name: String, by: Float) = label(24f, Color.WHITE).apply {
        text = s; contentDescription = name; gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(px(48), px(48))
        setOnClickListener { Prefs.offset = (Prefs.offset + by).coerceIn(-10f, 10f) }
    }
}
