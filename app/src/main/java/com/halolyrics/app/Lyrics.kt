package com.halolyrics.app

import kotlin.math.max
import kotlin.math.min

/** All times are seconds into the song. */
class Word(val start: Double, val text: String) {
    var end = start
}

class Line(var start: Double, val text: String, var words: List<Word>, var end: Double? = null)

class Lyrics(val lines: List<Line>, val synced: Boolean) {
    /** Index of the last line that has started, or -1 before the first. */
    fun indexAt(t: Double): Int {
        var lo = 0
        var hi = lines.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].start <= t) lo = mid + 1 else hi = mid
        }
        return lo - 1
    }
}

object LyricsParser {
    private const val TOGETHER = .3
    private const val STAMP = """\d+:\d+(?:[.:]\d+)?"""
    private val lineTag = Regex("""\[($STAMP)]""")
    private val wordTag = Regex("""<($STAMP)>""")

    /** LRC, including the enhanced form with a <mm:ss.xx> tag before each word. Null when nothing is timed. */
    fun lrc(text: String): Lyrics? {
        val out = mutableListOf<Line>()
        for (raw in text.lines()) {
            val stamps = lineTag.findAll(raw).map { seconds(it.groupValues[1]) }.toList()
            if (stamps.isEmpty()) continue
            val body = raw.replace(lineTag, "").trim()
            val tags = wordTag.findAll(body).toList()
            val words = tags.mapIndexedNotNull { i, m ->
                val stop = tags.getOrNull(i + 1)?.range?.first ?: body.length
                val s = body.substring(m.range.last + 1, stop)
                if (s.isBlank()) null else Word(seconds(m.groupValues[1]), s)
            }
            val plain = body.replace(wordTag, "").trim()
            // Word tags hold absolute times, so they are only right for a line that is sung once.
            for (s in stamps) out += Line(s, plain, if (stamps.size == 1) words else emptyList())
        }
        if (out.isEmpty()) return null
        return finish(out.sortedBy { it.start }, true)
    }

    /**
     * LRCLIB's "lyricsfile", which carries real per-word times. It is YAML, but only a small fixed part of it is
     * needed. Returns null for anything unexpected, so the caller falls back to the plain LRC.
     */
    fun lyricsfile(text: String): Lyrics? = runCatching {
        val out = mutableListOf<Line>()
        var lineText: String? = null
        var lineStart = 0.0
        var lineEnd: Double? = null
        var wordText: String? = null
        var words = mutableListOf<Word>()
        fun flush() {
            lineText?.let { out += Line(lineStart, it.trim(), words, lineEnd) }
            lineText = null; lineEnd = null; wordText = null; words = mutableListOf()
        }
        var inLines = false
        for (raw in text.lines()) {
            if (raw.isBlank()) continue
            val indent = raw.length - raw.trimStart().length
            val s = raw.trim()
            if (indent == 0 && !s.startsWith("- ")) { inLines = s == "lines:"; continue }
            if (!inLines) continue
            val item = s.startsWith("- ")
            val pair = s.removePrefix("- ").trimStart()
            val key = pair.substringBefore(':')
            val value = pair.substringAfter(':').trim()
            when {
                indent == 0 && item -> { flush(); require(key == "text"); lineText = scalar(value) }
                item -> { require(key == "text"); wordText = scalar(value) }
                key == "start_ms" && wordText != null -> {
                    if (wordText!!.isNotBlank()) words += Word(value.toDouble() / 1000, wordText!!)
                }
                key == "start_ms" -> lineStart = value.toDouble() / 1000
                key == "end_ms" && wordText == null -> lineEnd = value.toDoubleOrNull()?.div(1000)
            }
        }
        flush()
        if (out.isEmpty()) null else finish(out.sortedBy { it.start }, true)
    }.getOrNull()

    /** Lyrics without times are spread evenly over the song. */
    fun plain(text: String, duration: Double): Lyrics? {
        val rows = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (rows.isEmpty()) return null
        val total = if (duration > 0) duration else rows.size * 4.0
        return finish(rows.mapIndexed { i, s -> Line(i * total / rows.size, s, emptyList()) }, false)
    }

    private fun scalar(v: String): String = when {
        v.startsWith("'") -> { require(v.length > 1 && v.endsWith("'")); v.substring(1, v.length - 1).replace("''", "'") }
        v.startsWith("\"") -> {
            require(v.length > 1 && v.endsWith("\""))
            Regex("""\\(u[0-9a-fA-F]{4}|x[0-9a-fA-F]{2}|.)""").replace(v.substring(1, v.length - 1)) {
                val e = it.groupValues[1]
                when {
                    e.length > 1 -> e.drop(1).toInt(16).toChar().toString()
                    e == "n" || e == "t" -> " "
                    else -> e
                }
            }
        }
        else -> { require(v.isEmpty() || v[0] !in "|>&*{[!"); v }
    }

    private fun seconds(s: String): Double {
        val (m, rest) = s.split(":", limit = 2)
        return m.toInt() * 60 + rest.replace(':', '.').toDouble()
    }

    private fun finish(lines: List<Line>, synced: Boolean): Lyrics {
        val out = lines.mapIndexed { i, l ->
            // Skip lines that start together with this one, such as a translation or a backing vocal.
            val next = lines.drop(i + 1).firstOrNull { it.start > l.start + TOGETHER }?.start ?: (l.start + 6)
            var end = l.end ?: min(next, l.start + max(2.0, max(1, l.text.length) * .33 + 1.2))
            val text = l.text.ifEmpty { "♪" }
            var words = l.words
            // Backing vocals in brackets often come with almost no time. Give them enough to be seen, over the next line.
            val count = split(text).size
            if (end - l.start < max(.25, count * .08)) {
                end = l.start + max(.8, count * .3)
                words = emptyList()
            }
            if (words.isEmpty()) words = estimate(text, l.start, end)
            words.forEachIndexed { j, w -> w.end = max(w.start, words.getOrNull(j + 1)?.start ?: end) }
            Line(l.start, text, words, end)
        }
        return Lyrics(out, synced)
    }

    /** Guess word times from word lengths. */
    private fun estimate(text: String, start: Double, end: Double): List<Word> {
        val parts = split(text)
        val total = parts.sumOf { it.trim().length + 1 }
        val span = max(.0, end - start) * .92
        var t = start
        return parts.map { p -> Word(t, p).also { t += span * (p.trim().length + 1) / total } }
    }

    /** Words keep their trailing space. Chinese and Japanese have no spaces, so each character is its own word. */
    internal fun split(text: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        fun flush() { if (cur.isNotEmpty()) out += cur.toString(); cur.clear() }
        for (ch in text) {
            val cjk = Character.isIdeographic(ch.code) || ch in '\u3040'..'\u30ff'
            val afterSpace = cur.isNotEmpty() && cur.last().isWhitespace()
            val afterCjk = cur.isNotEmpty() && (Character.isIdeographic(cur[0].code) || cur[0] in '\u3040'..'\u30ff')
            if (!ch.isWhitespace() && (afterSpace || (cjk && cur.isNotEmpty()) || (afterCjk && ch.isLetterOrDigit()))) flush()
            cur.append(ch)
        }
        flush()
        return out.ifEmpty { listOf(text) }
    }
}

/**
 * The dissolve crosses a line at one constant speed: the line's width over the time its glow takes, so both take
 * equally long. It starts just late enough that it never reaches a word before that word's glow has finished.
 */
class SweepPlan(words: List<Word>, widths: FloatArray, fontSize: Float) {
    val soft = fontSize * .4f
    private val t0 = words.first().start
    val duration = words.last().end - t0
    /** False for lines without time of their own, such as a translation that shares a timestamp. */
    val active = duration >= .15 && widths.sum() > 0
    val speed = if (active) widths.sum() / duration else 0.0
    /** When the dissolve front reaches each word. */
    val at = DoubleArray(words.size)
    val end: Double
    /** When the dissolve starts. The line is whole and its glow is over. */
    val begin get() = at[0]
    /** When its last letter is gone. Only particles are left then, until [end]. */
    val gone get() = end - LIFE - .1

    init {
        if (active) {
            var x = 0.0
            var lag = 0.0
            for (j in words.indices) {
                at[j] = x / speed
                x += widths[j]
                lag = max(lag, words[j].end - t0 - at[j])
            }
            lag += WAIT
            for (j in at.indices) at[j] += t0 + lag
            end = t0 + lag + duration + soft / speed + LIFE + .1
        } else end = t0
    }

    companion object {
        const val WAIT = .2 // shortest pause after a word's glow
        const val LIFE = 1.1 // particle lifetime
    }
}
