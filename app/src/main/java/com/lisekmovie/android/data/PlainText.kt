package com.lisekmovie.android.data

/**
 * Text that comes from somebody else, made safe to show: no control characters, none of the
 * invisible ones that reorder it, and not too long. Always shown as plain text.
 */
object PlainText {
    /** One line of at most [max] characters. */
    fun line(text: String?, max: Int): String = clean(text, max, breaks = false)

    /** Text that keeps its line breaks. */
    fun lines(text: String?, max: Int): String = clean(text, max, breaks = true)

    private fun clean(text: String?, max: Int, breaks: Boolean): String {
        val kept = text.orEmpty().trim().filter { (breaks && it == '\n') || !it.isISOControl() && !isInvisible(it) }
        // Whole characters: an emoji is two of Java's.
        val cut = if (kept.codePointCount(0, kept.length) <= max) kept.length else kept.offsetByCodePoints(0, max)
        return kept.substring(0, cut).trim()
    }

    private fun isInvisible(c: Char) =
        c in '\u200b'..'\u200f' || c in '\u202a'..'\u202e' || c in '\u2060'..'\u2069'
}
