package com.halolyrics.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTest {
    @Test fun `plain lrc gets estimated words inside its line`() {
        val l = LyricsParser.lrc("[ti:x]\n[00:10.00]Hello big world\n[00:12.50]\n[01:00.00][00:20.00]Again")!!
        assertEquals(listOf(10.0, 12.5, 20.0, 60.0), l.lines.map { it.start })
        assertEquals("♪", l.lines[1].text)
        assertEquals(listOf("Hello ", "big ", "world"), l.lines[0].words.map { it.text })
        assertEquals(12.5, l.lines[0].words.last().end, 1e-9)
        assertEquals(-1, l.indexAt(9.9)); assertEquals(0, l.indexAt(10.0)); assertEquals(3, l.indexAt(99.0))
        assertNull(LyricsParser.lrc("no times here"))
    }

    @Test fun `word tags are used`() {
        val w = LyricsParser.lrc(DEMO)!!.lines[1].words
        assertEquals("Streetlights hum a quiet tune", w.joinToString("") { it.text })
        assertEquals(4.9, w[0].end, 1e-9)
    }

    @Test fun `lyricsfile gives real word times`() {
        val l = LyricsParser.lyricsfile("""
            |version: '1.0'
            |metadata:
            |  title: X
            |lines:
            |- text: Don't go
            |  start_ms: 33370
            |  end_ms: 34667
            |  words:
            |  - text: 'Don''t '
            |    start_ms: 33370
            |  - text: go
            |    start_ms: 33803
            |- text: Bye
            |  start_ms: 36000
            |plain: |-
            |  - text: not a line
        """.trimMargin())!!
        assertEquals(2, l.lines.size)
        assertEquals(listOf("Don't ", "go"), l.lines[0].words.map { it.text })
        assertEquals(33.803, l.lines[0].words[0].end, 1e-9)
        assertEquals(34.667, l.lines[0].words[1].end, 1e-9)
        assertNull(LyricsParser.lyricsfile("lines:\n- text: |\n    block"))
    }

    @Test fun `text without spaces can wrap`() {
        assertEquals(listOf("君", "の", "名", "は", "love ", "me"), LyricsParser.split("君の名はlove me"))
    }

    @Test fun `dissolve is constant speed, as long as the glow, and never overtakes it`() {
        val line = LyricsParser.lrc(DEMO)!!.lines[1]
        val widths = floatArrayOf(300f, 90f, 30f, 120f, 100f)
        val p = SweepPlan(line.words, widths, 80f)
        var x = 0f
        for (j in widths.indices) {
            assertEquals(x / p.speed, p.at[j] - p.at[0], 1e-6)
            assertTrue(p.at[j] >= line.words[j].end + SweepPlan.WAIT - 1e-9)
            x += widths[j]
        }
        assertEquals(p.duration, x / p.speed, 1e-6)
        assertFalse(SweepPlan(listOf(Word(1.0, "a")), floatArrayOf(10f), 80f).active)
    }

    @Test fun `titles are cleaned for searching`() {
        assertEquals("Yellow", Matcher.title("Coldplay - Yellow (Official Video)", "ColdplayVEVO"))
        assertEquals("Heroes", Matcher.title("Heroes - 2017 Remaster", "David Bowie"))
        assertEquals("Stay (I Missed You)", Matcher.title("Stay (I Missed You)", "Lisa Loeb"))
        assertEquals("Tyler", Matcher.artist("Tyler, The Creator"))
    }

    @Test fun `pick wants the right song and length`() {
        fun m(t: String, a: String, d: Double, words: Boolean = false) =
            Match(t, a, "", d, false, "[00:01.00]x", if (words) "y" else null, "x")
        val song = Song("Yellow", "Coldplay", "", 267.0)
        val word = m("Yellow", "Coldplay", 268.0, true)
        assertEquals(word, Matcher.pick(listOf(m("Yellow", "Coldplay", 267.0), word, m("Yellow", "Other", 267.0, true)), song))
        assertNull(Matcher.pick(listOf(m("Yellow Submarine", "The Beatles", 267.0)), song))
        assertNull(Matcher.pick(listOf(m("Yellow", "Coldplay", 320.0)), song)!!.synced) // other recording: text only
    }

    @Test fun `backing vocals with almost no time still animate`() {
        // As LRCLIB has it for a real song: the bracketed line lasts as long as the gap to the next one.
        val l = LyricsParser.lyricsfile("lines:\n- text: (so low)\n  start_ms: 153060\n  end_ms: 153180\n  words:\n" +
            "  - text: '(so '\n    start_ms: 153060\n  - text: low)\n    start_ms: 153180\n" +
            "- text: Next line\n  start_ms: 153180\n  end_ms: 156180")!!
        val w = l.lines[0].words
        assertTrue(SweepPlan(w, floatArrayOf(100f, 100f), 80f).active)
        assertEquals(153.86, w.last().end, 1e-6)
        assertTrue(w.all { it.end - it.start > .2 })
        // The same line and its translation share a time
        val both = LyricsParser.lrc("[00:10.00]Hello there\n[00:10.00]Hola\n[00:14.00]Bye")!!
        assertEquals(14.0, both.lines[0].words.last().end, 1e-9)
        assertTrue(both.lines[1].words.last().end > 12)
    }

    @Test fun `a single tone lights up its own band`() {
        val out = FloatArray(Spectrum.BANDS)
        fun loudest(hz: Int): Int {
            val fft = ByteArray(1024)
            fft[2 * (hz * 1024 / 48000)] = 100
            Spectrum.bands(fft, 48000, out)
            return out.indices.maxBy { out[it] }
        }
        val (low, mid, high) = listOf(100, 1000, 8000).map(::loudest)
        assertTrue("$low $mid $high", low < 8 && mid in 16..22 && high in 29..35)
        Spectrum.bands(ByteArray(1024), 48000, out)
        assertTrue(out.all { it == 0f })
    }

    @Test fun `the ghost repeats the sound a second later and silence stays still`() {
        val live = FloatArray(1)
        val v = Versions(live)
        val ghost = HashMap<Long, Float>()
        for (t in 0L..4000L step 16) {
            live[0] = if (t in 496..800) 1f else 0f
            v.step(t, .016f)
            ghost[t] = v.all[1][0]
            if (t < 496) assertTrue(v.all.all { it[0] == 0f })
            if (t == 496L) assertEquals(1f, v.all[3][0], .01f)   // a hit shows at once
            if (t == 800L) assertTrue(v.all[3][0] < 1.3f && v.all[2][0] > .3f)
        }
        assertEquals(0f, ghost[1440L]!!, 0f)
        assertEquals(1f, ghost[1520L]!!, 0f)
        assertEquals(0f, ghost[1840L]!!, 0f)
        assertTrue(v.all.all { it[0] < .01f })
    }

    @Test fun `finds the like button and never the opposite`() {
        fun read(name: String, id: String = "x") = LikeButton.read(name, id)
        for (n in listOf("Like", "Add to Liked Songs", "Thumbs up", "Favorite", "Save to collection")) assertEquals(n, LikeButton.LIKE, read(n))
        for (n in listOf("Unlike", "Remove from Liked Songs", "Undo like", "Liked")) assertEquals(n, LikeButton.LIKED, read(n))
        for (n in listOf("Dislike", "Thumbs down", "Shuffle off", "Repeat off")) assertEquals(n, LikeButton.OTHER, read(n))
        assertEquals(LikeButton.LIKE, read("Mag ich", "com.player.ADD_TO_COLLECTION"))
        assertEquals(LikeButton.LIKED, read("Entfernen", "com.player.REMOVE_FROM_COLLECTION"))
    }

    @Test fun `linear height favours loud sounds and both agree at the top`() {
        fun level(strength: Int, linear: Float): Float {
            val fft = ByteArray(1024).also { it[2 * 21] = strength.toByte(); it[2 * 21 + 1] = strength.toByte() }
            return FloatArray(Spectrum.BANDS).also { Spectrum.bands(fft, 48000, it, linear) }.max()
        }
        val (log, both, linear) = listOf(0f, .5f, 1f).map { level(15, it) }
        assertTrue("$log $both $linear", linear < .3f && log > .5f)
        assertEquals((log + linear) / 2, both, .001f)
        assertEquals(1f, level(127, 0f), .01f)
        assertEquals(1f, level(127, 1f), .01f)
    }
}
