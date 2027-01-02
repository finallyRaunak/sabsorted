package com.itoolverse.sabsorted.ui.brand

import java.util.Locale

private const val JOINER = 0x200D

// The signs that join two consonants in Devanagari, Bengali, Gujarati, Oriya, Telugu and Malayalam.
private const val VIRAMAS = "\u094D\u09CD\u0ACD\u0B4D\u0C4D\u0D4D"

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
    return head + name.substring(afterLetter, clusterEnd(name, afterLetter))
}

// Not BreakIterator: before Android 15 it cuts a conjunct such as श्री after its virama, leaving a half sign.
private fun clusterEnd(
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

private fun isShownLetter(point: Int): Boolean = Character.isLetter(point) && !isOneOf(point, BLANK_LETTERS)

private fun isOneOf(
    point: Int,
    chars: String,
): Boolean = Character.isBmpCodePoint(point) && point.toChar() in chars

private fun sameScript(
    one: Int,
    other: Int,
): Boolean = Character.UnicodeScript.of(one) == Character.UnicodeScript.of(other)
