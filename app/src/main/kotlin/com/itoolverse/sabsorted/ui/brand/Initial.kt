package com.itoolverse.sabsorted.ui.brand

import java.util.Locale

private const val JOINER = 0x200D

// The signs that join two consonants: Devanagari, Bengali, Gurmukhi, Gujarati, Oriya, Tamil, Telugu, Kannada,
// Malayalam and Sinhala.
private const val VIRAMAS = "\u094D\u09CD\u0A4D\u0ACD\u0B4D\u0BCD\u0C4D\u0CCD\u0D4D\u0DCA"

// Letters that draw as nothing.
private const val BLANK_LETTERS = "\u115F\u1160\u3164\uFFA0"

private val MARKS =
    setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK).map { it.toInt() }

/** The first letter of a name as a whole character, upper-cased, or null when there is no letter. */
fun initialOf(name: String): String? {
    var start = 0
    while (start < name.length && !isShownLetter(name.codePointAt(start))) {
        start += Character.charCount(name.codePointAt(start))
    }
    if (start == name.length) return null
    val afterLetter = start + Character.charCount(name.codePointAt(start))
    val letter = name.substring(start, afterLetter)
    val upper = letter.uppercase(Locale.ROOT)
    val head = if (upper.codePointCount(0, upper.length) == 1) upper else letter
    val rest = name.substring(afterLetter, clusterEnd(name, afterLetter))
    // A joiner at the end has nothing to join.
    return head + rest.trimEnd(JOINER.toChar())
}

// Not BreakIterator: before Android 15 it cuts a conjunct such as श्री after its virama, leaving a half sign.
internal fun clusterEnd(
    name: String,
    from: Int,
): Int {
    var end = from
    var virama: Int? = null
    while (end < name.length) {
        val point = name.codePointAt(end)
        val joined = virama != null && isShownLetter(point) && sameScript(point, virama)
        if (!joined && point != JOINER && Character.getType(point) !in MARKS) break
        if (joined) virama = null
        if (isOneOf(point, VIRAMAS)) virama = point
        end += Character.charCount(point)
    }
    return end
}

// A modifier letter, such as an apostrophe-like mark or the Arabic stretching line, is not one to show.
private fun isShownLetter(point: Int): Boolean =
    Character.isLetter(point) &&
        Character.getType(point) != Character.MODIFIER_LETTER.toInt() &&
        !isOneOf(point, BLANK_LETTERS)

private fun isOneOf(
    point: Int,
    chars: String,
): Boolean = Character.isBmpCodePoint(point) && point.toChar() in chars

private fun sameScript(
    one: Int,
    other: Int,
): Boolean = Character.UnicodeScript.of(one) == Character.UnicodeScript.of(other)
