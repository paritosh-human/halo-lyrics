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
        assertEquals(p.at.last() + (widths.last() + p.soft) / p.speed, p.gone, 1e-3)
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

    @Test fun `each range finds only its own beats`() {
        val live = FloatArray(Spectrum.BANDS)
        val v = Voices(live)
        val beats = IntArray(Voices.COUNT)
        for (n in 0 until 500) { // 8 seconds: bass twice a second, treble four times, a steady middle
            val was = v.pulse.copyOf()
            live.fill(.4f)
            for (i in 0 until Voices.SIZE) {
                live[i] = if (n % 31 < 6) .9f else .3f
                live[live.size - 1 - i] = if (n % 16 < 4) .5f else .1f
            }
            v.step(.016f, true)
            if (n > 60) for (k in beats.indices) if (v.pulse[k] > was[k]) beats[k]++
        }
        assertEquals("${beats.toList()}", 14f, beats[0].toFloat(), 1f)
        assertEquals("${beats.toList()}", 27f, beats[3].toFloat(), 1f)
        assertEquals(0, beats[1] + beats[2])
        live.fill(0f)
        repeat(200) { v.step(.016f, true) }
        assertTrue(v.level.all { it < .01f } && v.pulse.all { it < .01f })
    }

    @Test fun `finds the like button and never the opposite`() {
        fun read(name: String, id: String = "x") = LikeButton.read(name, id)
        for (n in listOf("Like", "Add to Liked Songs", "Thumbs up", "Favorite", "Save to collection")) assertEquals(n, LikeButton.LIKE, read(n))
        for (n in listOf("Unlike", "Remove from Liked Songs", "Undo like", "Liked")) assertEquals(n, LikeButton.LIKED, read(n))
        for (n in listOf("Dislike", "Thumbs down", "Shuffle off", "Repeat off")) assertEquals(n, LikeButton.OTHER, read(n))
        assertEquals(LikeButton.LIKE, read("Mag ich", "com.player.ADD_TO_COLLECTION"))
        assertEquals(LikeButton.LIKED, read("Entfernen", "com.player.REMOVE_FROM_COLLECTION"))
    }

    @Test fun `pace compares words around now with the whole song`() {
        val slow = (0 until 10).joinToString("\n") { "[00:%02d.00]one two three".format(it * 4) }
        val fast = (0 until 10).joinToString("\n") { "[00:%02d.00]one two three four five six seven eight nine ten".format(40 + it * 2) }
        val l = LyricsParser.lrc("$slow\n$fast\n[01:00.00]\n[01:30.00]end")!!
        val (calm, quick, silent) = listOf(18.0, 50.0, 75.0).map { Pace.at(l, it) }
        assertTrue("$calm $quick", calm < .4f && quick > .7f)
        assertEquals(0f, silent, 0f)
    }

    @Test fun `palette finds a cover's colours and keeps words readable`() {
        fun hue(c: Int) = Palette.hsv(c)[0]
        val cover = IntArray(1000) { if (it < 600) 0xff1040c0.toInt() else if (it < 900) 0xffd02010.toInt() else -1 }
        val t = Palette.of(cover)
        assertEquals(224f, hue(t.a), 12f)
        assertTrue("${hue(t.b)}", hue(t.b) < 20 || hue(t.b) > 345)
        assertEquals(0xff1040c0.toInt(), Palette.hsv(0xff1040c0.toInt()).let { (h, s, v) -> Palette.rgb(h, s, v) })
        // Warmer means more red against blue.
        fun warmth(c: Int) = (c shr 16 and 255).toFloat() / ((c shr 16 and 255) + (c and 255))
        for (c in listOf(t.a, t.b, 0xff2d9a4f.toInt(), 0xff606060.toInt()))
            assertTrue(warmth(Palette.vary(c, 1f, 0f)) > warmth(Palette.vary(c, 0f, 0f)))
        // Even an all yellow cover stays dark enough for white words.
        val y = Palette.vary(Palette.of(IntArray(100) { 0xffffee00.toInt() }).a, 1f, 0f)
        assertTrue((.2126 * (y shr 16 and 255) + .7152 * (y shr 8 and 255) + .0722 * (y and 255)) / 255 < Palette.LIGHTEST + .01)
        assertTrue(Palette.of(IntArray(100) { 0xff808080.toInt() }).dynamic)
    }

    @Test fun `a hard song drives the ring and a calm one does not`() {
        fun drive(level: (Int) -> Float) = Intensity().run {
            for (n in 0 until 400) step(FloatArray(Spectrum.BANDS) { level(n) }, .025f)
            value
        }
        assertEquals(0f, drive { .45f + .03f * (it / 40 % 2) }, .05f) // slow swells
        assertTrue(drive { if (it % 8 < 2) .95f else .58f } > .6f) // full, and hitting again and again
        assertEquals(0f, drive { 0f }, 0f)
    }

    @Test fun `feels a beat through the sensor but not noise or a moving hand`() {
        val rnd = java.util.Random(1)
        fun feel(before: Tremor? = null, shake: (Double) -> Double): Triple<Boolean, Int, Tremor> {
            val t = Tremor(Spectrum.BANDS, before)
            var up = false
            var beats = 0
            for (n in 0 until 400 * 12) {
                val s = n / 400.0
                val noise = { (rnd.nextGaussian() * .02).toFloat() }
                t.add(1 + (s * 1e9).toLong(), noise(), noise(), 9.81f + shake(s).toFloat() + noise())
                if (s > 4 && t.music) {
                    val v = t.levels.max()
                    if (!up && v > .6f) { up = true; beats++ } else if (up && v < .3f) up = false
                }
            }
            return Triple(t.music, beats, t)
        }
        repeat(8) { feel { 0.0 }.let { assertTrue(!it.first && it.second == 0) } }
        assertEquals(false, feel { 3 * Math.sin(it * 12) }.first) // waving it about
        val song = { s: Double -> .15 * Math.exp(-(s * 2 % 1) * 6) * Math.sin(s * 2 * Math.PI * 90) }
        val first = feel(null, song)
        assertTrue(first.first && first.second >= 8) // it needs some seconds to learn the noise
        val again = feel(first.third, song)
        assertTrue(again.first)
        assertEquals(16f, again.second.toFloat(), 2f) // two a second for eight seconds
    }
}
