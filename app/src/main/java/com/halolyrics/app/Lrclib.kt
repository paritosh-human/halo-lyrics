package com.halolyrics.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.math.abs

data class Song(val title: String, val artist: String, val album: String, val duration: Double)

class Match(
    val title: String, val artist: String, val album: String, val duration: Double,
    val instrumental: Boolean, val synced: String?, val wordSync: String?, val plain: String?,
) {
    fun parse(songDuration: Double): Lyrics? =
        wordSync?.let(LyricsParser::lyricsfile)
            ?: synced?.let(LyricsParser::lrc)
            ?: plain?.let { LyricsParser.plain(it, songDuration) }

    /** The same lyrics without their times, for a recording whose length does not fit. */
    fun untimed() = Match(title, artist, album, duration, instrumental, null, null, plain)
}

/** Works out what to search for and which result is the right song. */
object Matcher {
    private val noise = "feat|ft\\.|featuring|with |remaster|version|official|video|audio|lyric|explicit|mono|stereo|edit|from "
    private val brackets = Regex("""\s*[(\[][^)\]]*(?:$noise)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
    private val suffix = Regex("""\s+-\s+[^-]*(?:$noise|single|live).*$""", RegexOption.IGNORE_CASE)

    fun artist(raw: String) = raw
        .replace(Regex("""\s+-\s+Topic$"""), "").replace(Regex("""VEVO$"""), "")
        .split(Regex("""[,;]|\s(?:feat|ft)\.?\s""", RegexOption.IGNORE_CASE)).first().trim()

    fun title(raw: String, artist: String): String {
        var t = raw.replace(brackets, "")
        // Video titles are often "Artist - Song"
        val dash = t.indexOf(" - ")
        if (dash > 0 && artist.isNotBlank() && similar(t.substring(0, dash), artist(artist))) t = t.substring(dash + 3)
        return t.replace(suffix, "").trim().ifEmpty { raw.trim() }
    }

    fun pick(found: List<Match>, song: Song): Match? {
        val title = title(song.title, song.artist)
        val artist = artist(song.artist)
        val fits = found.filter {
            similar(title(it.title, it.artist), title) && (artist.isBlank() || similar(it.artist, artist))
        }
        fun gap(m: Match) = if (song.duration <= 0 || m.duration <= 0) 0.0 else abs(m.duration - song.duration)
        return fits.filter { (it.synced != null || it.wordSync != null) && gap(it) <= 4 }
            .minByOrNull { gap(it) + if (it.wordSync != null) 0 else 2 }
            ?: fits.filter { it.instrumental && gap(it) <= 4 }.minByOrNull(::gap)
            ?: fits.filter { it.plain != null }.minByOrNull(::gap)?.untimed()
    }

    private fun key(s: String) = s.lowercase().replace(Regex("""[^\p{L}\p{N}\p{M}]"""), "")

    private fun similar(a: String, b: String): Boolean {
        val x = key(a)
        val y = key(b)
        return x == y || (x.isNotEmpty() && y.isNotEmpty() && (x in y || y in x))
    }
}

/** Client for lrclib.net, a free community lyrics database. Blocking: call it off the main thread. */
object Lrclib {
    private lateinit var dir: File

    fun init(context: Context) { dir = File(context.filesDir, "lyrics").apply { mkdirs() } }

    fun find(song: Song): Match? {
        cached(song)?.let { return it }
        val artist = Matcher.artist(song.artist)
        val title = Matcher.title(song.title, song.artist)
        val match = Matcher.pick(search(title, artist), song)
            ?: Matcher.pick(query("q" to "$title $artist"), song)
        return match?.also { remember(song, it) }
    }

    fun search(title: String, artist: String): List<Match> =
        if (artist.isBlank()) query("track_name" to title) else query("track_name" to title, "artist_name" to artist)

    fun remember(song: Song, m: Match) {
        val o = JSONObject().put("trackName", m.title).put("artistName", m.artist).put("albumName", m.album)
            .put("duration", m.duration).put("instrumental", m.instrumental)
            .put("syncedLyrics", m.synced).put("plainLyrics", m.plain)
            .put("hasWordSync", m.wordSync != null).put("lyricsfile", m.wordSync)
        runCatching { file(song).writeText(o.toString()) }
    }

    private fun cached(song: Song) = runCatching { read(JSONObject(file(song).readText())) }.getOrNull()

    private fun file(song: Song): File {
        val id = "${song.title}\n${song.artist}\n${song.duration.toInt()}"
        val hash = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.json")
    }

    private fun query(vararg params: Pair<String, String>): List<Match> {
        val q = params.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
        val c = URL("https://lrclib.net/api/search?$q").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "HaloLyrics/1.0 (Android)")
            val a = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
            return (0 until a.length()).map { read(a.getJSONObject(it)) }
        } finally {
            c.disconnect()
        }
    }

    private fun read(o: JSONObject): Match {
        fun text(k: String) = if (o.isNull(k)) null else o.optString(k).ifBlank { null }
        return Match(
            text("trackName").orEmpty(), text("artistName").orEmpty(), text("albumName").orEmpty(),
            o.optDouble("duration", 0.0), o.optBoolean("instrumental"), text("syncedLyrics"),
            if (o.optBoolean("hasWordSync")) text("lyricsfile") else null, text("plainLyrics"),
        )
    }
}
