package com.halolyrics.app

import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.Rating
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.Executors

/** What is playing, where in the song it is, and its lyrics. Main thread only. */
object Playback {
    enum class Status { IDLE, SEARCHING, READY, INSTRUMENTAL, NOT_FOUND, OFFLINE, OFF }

    var song: Song? = null; private set
    var lyrics: Lyrics? = null; private set
    var status = Status.IDLE; private set
    var art: Bitmap? = null; private set

    private val main = Handler(Looper.getMainLooper())
    private val network = Executors.newSingleThreadExecutor()
    private val listeners = LinkedHashSet<() -> Unit>()
    private var controllers = emptyMap<MediaController, MediaController.Callback>()
    private var controller: MediaController? = null
    private var demo: Demo? = null
    private var jumpedTo = 0.0
    private var jumpedAt = -10_000L
    private val lookup = Runnable { find() }
    private var failures = 0
    /** A new song's lyrics are still being looked up and could come any moment, so nothing takes their place yet. */
    var settling = false; private set
    private val settled = Runnable { settling = false; changed() }

    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    fun changed() = listeners.toList().forEach { it() }

    val playing get() = demo?.playing ?: (controller?.playbackState?.state == PlaybackState.STATE_PLAYING)

    /** Position in the lyrics, including the user's timing offset. */
    fun position(): Double {
        demo?.let { return it.position() }
        val s = controller?.playbackState ?: return 0.0
        val now = SystemClock.elapsedRealtime()
        // After a jump, show the new place at once instead of waiting for the player to report it.
        if (now - jumpedAt < 1500 && s.lastPositionUpdateTime < jumpedAt)
            return jumpedTo + if (s.state == PlaybackState.STATE_PLAYING) (now - jumpedAt) / 1000.0 else 0.0
        val moved = if (s.state == PlaybackState.STATE_PLAYING && s.lastPositionUpdateTime > 0)
            (SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed else 0f
        return (s.position + moved) / 1000.0 + Prefs.offset
    }

    /** Whether a jump in the position is this app's own doing. */
    val jumped get() = SystemClock.elapsedRealtime() - jumpedAt < 1500

    fun play() { demo?.let { if (!it.playing) togglePlay() } ?: controller?.transportControls?.play() }
    fun pause() { demo?.let { if (it.playing) togglePlay() } ?: controller?.transportControls?.pause() }
    fun togglePlay() {
        demo?.let { it.toggle(); changed(); return }
        controller?.transportControls?.run { if (playing) pause() else play() }
    }
    fun next() { if (demo != null) stopDemo() else controller?.transportControls?.skipToNext() }
    fun previous() { if (demo != null) seekTo(0.0) else controller?.transportControls?.skipToPrevious() }
    fun seekTo(t: Double) {
        jumpedTo = t
        jumpedAt = SystemClock.elapsedRealtime()
        demo?.let { it.seek(t); changed(); return }
        val c = controller ?: return
        c.transportControls.seekTo(((t - Prefs.offset) * 1000).toLong().coerceAtLeast(0))
        changed()
    }

    enum class Like { DONE, ALREADY, UNAVAILABLE }

    /** Likes the song in the music app, if that app offers it to others. Never takes a like back. */
    fun like(): Like {
        val c = controller.takeIf { demo == null } ?: return Like.UNAVAILABLE
        val state = c.playbackState ?: return Like.UNAVAILABLE
        val buttons = state.customActions.map { it to LikeButton.read("${it.name}", it.action) }
        if (buttons.any { it.second == LikeButton.LIKED }) return Like.ALREADY
        buttons.find { it.second == LikeButton.LIKE }?.let { (b, _) ->
            c.transportControls.sendCustomAction(b, b.extras)
            return Like.DONE
        }
        if (state.actions and PlaybackState.ACTION_SET_RATING == 0L) return Like.UNAVAILABLE
        val now = c.metadata?.getRating(MediaMetadata.METADATA_KEY_USER_RATING)
        if (now != null && (now.hasHeart() || now.isThumbUp)) return Like.ALREADY
        c.transportControls.setRating(when (c.ratingType) {
            Rating.RATING_HEART -> Rating.newHeartRating(true)
            Rating.RATING_THUMB_UP_DOWN -> Rating.newThumbRating(true)
            else -> return Like.UNAVAILABLE
        })
        return Like.DONE
    }

    // Volume, of this phone or of the speaker the music is cast to

    private val remote get() = controller?.takeIf {
        demo == null && it.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE
    }
    fun maxVolume(audio: AudioManager) = remote?.playbackInfo?.maxVolume ?: audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    fun volume(audio: AudioManager) = remote?.playbackInfo?.currentVolume ?: audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    fun setVolume(audio: AudioManager, v: Int) {
        remote?.setVolumeTo(v, 0) ?: runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) }
    }

    // Players

    fun setControllers(list: List<MediaController>) {
        controllers.forEach { (c, cb) -> c.unregisterCallback(cb) }
        controllers = list.associateWith { c ->
            object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) = choose()
                override fun onMetadataChanged(metadata: MediaMetadata?) = choose()
            }.also { c.registerCallback(it, main) }
        }
        choose()
    }

    /** Follow the app that is playing, and stay with it while it is paused. */
    private fun choose() {
        val all = controllers.keys
        val current = all.find { it.sessionToken == controller?.sessionToken }
        fun MediaController.isPlaying() = playbackState?.state == PlaybackState.STATE_PLAYING
        controller = current?.takeIf { it.isPlaying() }
            ?: all.find { it.isPlaying() }
            ?: current
            ?: all.find { it.metadata != null }
        if (demo != null) {
            if (controller?.isPlaying() != true) return
            demo = null // real music takes over
        }
        val m = controller?.metadata
        val next = m?.let(::read)
        val picture = m?.run {
            getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        }
        // The picture can arrive later than the title, and every update carries a fresh copy of it.
        if (picture == null) { if (next != song) art = null }
        else if (art?.sameAs(picture) != true) art = picture
        show(next)
    }

    private fun read(m: MediaMetadata): Song? {
        val title = m.getString(MediaMetadata.METADATA_KEY_TITLE)?.ifBlank { null } ?: return null
        val artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        return Song(title, artist.orEmpty(), m.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
            m.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0) / 1000.0)
    }

    private fun show(next: Song?) {
        if (next != song) {
            song = next
            jumpedAt = -10_000L
            failures = 0
            lyrics = null
            main.removeCallbacks(lookup)
            status = if (next == null) Status.IDLE else if (Prefs.showLyrics) Status.SEARCHING else Status.OFF
            // Players often send the title first and the length a moment later.
            main.removeCallbacks(settled)
            settling = status == Status.SEARCHING
            if (settling) { main.postDelayed(lookup, 350); main.postDelayed(settled, SETTLE) }
        }
        changed()
    }

    // Lyrics

    fun retry() {
        if (song == null || demo != null) return
        status = Status.SEARCHING
        changed()
        find()
    }

    /** Turns lyrics on or off. While they are off, nothing is looked up. The demo always has them. */
    fun showLyrics(on: Boolean) {
        Prefs.showLyrics = on
        if (demo != null) return
        if (on) return retry()
        main.removeCallbacks(lookup)
        lyrics = null
        if (song != null) status = Status.OFF
        changed()
    }

    /** A sleeping phone can cut off the network, so try again when it wakes. */
    fun woke() { if (status == Status.OFFLINE) retry() }

    private fun find() {
        main.removeCallbacks(lookup)
        val s = song ?: return
        network.execute {
            val result = runCatching {
                val m = Lrclib.find(s)
                m to m?.parse(s.duration)
            }
            main.post {
                if (s != song || !Prefs.showLyrics) return@post
                val (m, l) = result.getOrNull() ?: (null to null)
                lyrics = l
                status = when {
                    result.isFailure -> Status.OFFLINE
                    l != null -> Status.READY
                    m?.instrumental == true -> Status.INSTRUMENTAL
                    else -> Status.NOT_FOUND
                }
                if (status == Status.OFFLINE && failures++ < 5) main.postDelayed(lookup, 15_000L * failures)
                changed()
            }
        }
    }

    /** Search by hand. [done] gets null when the service can't be reached. */
    fun search(title: String, artist: String, done: (List<Match>?) -> Unit) = network.execute {
        val r = runCatching { Lrclib.search(title, artist).filter { it.synced != null || it.plain != null } }.getOrNull()
        main.post { done(r) }
    }

    /** Use a hand-picked match for the current song, now and next time. */
    fun use(m: Match) {
        val s = song ?: return
        val l = m.parse(s.duration) ?: return
        network.execute { Lrclib.remember(s, m) }
        Prefs.showLyrics = true
        lyrics = l
        status = Status.READY
        changed()
    }

    private const val SETTLE = 3000L

    // Demo

    private class Demo {
        var playing = true
        private var from = SystemClock.elapsedRealtime()
        private var at = 0.0
        fun position() = (if (playing) at + (SystemClock.elapsedRealtime() - from) / 1000.0 else at) % 46.0
        fun seek(t: Double) { at = t; from = SystemClock.elapsedRealtime() }
        fun toggle() { seek(position()); playing = !playing }
    }

    fun startDemo() {
        demo = Demo()
        main.removeCallbacks(lookup)
        song = Song("Halo Demo", "Halo Lyrics", "", 46.0)
        lyrics = LyricsParser.lrc(DEMO)
        art = null
        status = Status.READY
        changed()
    }

    private fun stopDemo() {
        demo = null
        song = null
        lyrics = null
        status = Status.IDLE
        choose()
    }
}

/** What a music app's own button means for liking a song. Apps name these as they please. */
enum class LikeButton {
    LIKE, LIKED, OTHER;

    companion object {
        private val about = Regex("""\b(un)?(like|liked|love|loved|hearts?|favou?rites?|collection|thumbs? ?up)\b""")
        private val undo = Regex("""\b(unlike|unlove|unfavou?rite|undo|remove|delete|liked|loved)\b""")
        private val add = Regex("""\b(add|save)\b""")
        private val bad = Regex("""\b(dislike\w*|thumbs? ?down|hate|ban)\b""")

        fun read(name: String, id: String): LikeButton {
            // The name is what the listener sees. The id only helps when the name says nothing, as in other languages.
            for (raw in listOf(name, id.substringAfterLast('.'))) {
                val s = raw.replace(Regex("([a-z])([A-Z])"), "$1 $2").replace(Regex("[_-]"), " ").lowercase()
                if (bad.containsMatchIn(s)) return OTHER
                if (!about.containsMatchIn(s)) continue
                return if (undo.containsMatchIn(s) && !add.containsMatchIn(s)) LIKED else LIKE
            }
            return OTHER
        }
    }
}

/** Original lyrics written for this app. */
const val DEMO = """[00:01.00]♪
[00:04.00]<00:04.00>Streetlights <00:04.90>hum <00:05.40>a <00:05.70>quiet <00:06.40>tune
[00:08.00]<00:08.00>Painting <00:08.80>gold <00:09.40>across <00:10.10>the <00:10.40>room
[00:12.00]<00:12.00>Every <00:12.60>word <00:13.10>you <00:13.40>never <00:14.10>said
[00:16.00]<00:16.00>Glowing <00:16.80>softly <00:17.60>in <00:17.90>my <00:18.20>head
[00:20.00]<00:20.00>So <00:20.40>turn <00:20.80>it <00:21.10>up, <00:21.70>let <00:22.00>the <00:22.30>night <00:22.90>begin
[00:24.00]<00:24.00>Halo <00:24.80>light <00:25.40>beneath <00:26.10>the <00:26.40>skin
[00:28.00]<00:28.00>Sing <00:28.50>it <00:28.80>back <00:29.30>and <00:29.60>sing <00:30.00>it <00:30.30>loud
[00:32.00]<00:32.00>We're <00:32.50>the <00:32.80>brightest <00:33.70>in <00:34.00>the <00:34.30>crowd
[00:36.00]♪
[00:39.00]<00:39.00>Thanks <00:39.60>for <00:39.90>trying <00:40.50>Halo <00:41.20>Lyrics"""
