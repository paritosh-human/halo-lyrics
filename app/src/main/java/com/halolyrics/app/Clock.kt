package com.halolyrics.app

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.widget.TextClock

/** A look for the wake screen's clock. [time] is the 12-hour pattern, empty for no clock, and [date] goes on a line below. */
class Clock(
    val name: String, private val time: String, private val size: Float, private val family: String,
    private val style: Int = Typeface.NORMAL, private val date: String = "", private val lines: Float = 1f,
) {
    val hidden get() = time.isEmpty()

    fun applyTo(v: TextClock, scale: Float = 1f) {
        v.format12Hour = pattern(time)
        v.format24Hour = pattern(time.replace("hh", "HH").replace("h", "H"))
        v.textSize = size * scale
        v.typeface = Typeface.create(family, style)
        v.setLineSpacing(0f, lines)
    }

    private fun pattern(t: String): CharSequence = if (date.isEmpty()) t else SpannableString("$t\n$date").apply {
        setSpan(RelativeSizeSpan(.22f), t.length + 1, length, Spanned.SPAN_EXCLUSIVE_INCLUSIVE)
    }
}

/** The chosen one is saved by its place in this list, so only add to the end. */
val CLOCKS = listOf(
    Clock("Classic", "h:mm", 86f, "sans-serif"),
    Clock("Thin", "h:mm", 112f, "sans-serif-thin"),
    Clock("Bold", "h:mm", 100f, "sans-serif-black"),
    Clock("Stacked", "hh\nmm", 120f, "sans-serif-black", lines = .8f),
    Clock("With date", "h:mm", 90f, "sans-serif-light", date = "EEEE, d MMMM"),
    Clock("Seconds", "h:mm:ss", 68f, "monospace"),
    Clock("Serif", "h:mm", 96f, "serif", Typeface.ITALIC),
    Clock("None", "", 56f, "sans-serif"),
)
