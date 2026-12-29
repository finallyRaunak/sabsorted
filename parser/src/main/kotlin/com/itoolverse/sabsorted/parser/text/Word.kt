// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

/**
 * One word of RULE-6. [text] is folded and lower case; [cased] keeps the capitals;
 * [start], [end] are offsets into [MessageText.cased].
 */
@Suppress("LongParameterList") // Built in one place, from one span of the text.
internal class Word(
    val text: String,
    val cased: String,
    val start: Int,
    val end: Int,
    val sentence: Int,
    val amount: Amount?,
)

/** A stretch of the text, from [start] up to but not including [end]. */
internal class Span(
    val start: Int,
    val end: Int,
    val amount: Amount? = null,
    /** The word read here, where it is not the characters of the stretch. */
    val word: String? = null,
)

/** Cuts a folded text into the runs that RULE-6 calls words, before amounts are joined. */
internal object WordSplitter {
    private val MARKS =
        setOf(
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
        )

    fun isWordChar(code: Int): Boolean = Character.isLetterOrDigit(code) || Character.getType(code) in MARKS

    fun split(text: String): List<Span> {
        val spans = ArrayList<Span>()
        var i = 0
        while (i < text.length) {
            val stars = maskStars(text, i)
            if (stars == 0 && !isWordChar(text.codePointAt(i))) {
                i += Character.charCount(text.codePointAt(i))
            } else {
                val end = wordEnd(text, i)
                spans.add(Span(i, end))
                i = end
            }
        }
        return spans
    }

    private fun wordEnd(
        text: String,
        start: Int,
    ): Int {
        var i = start
        while (i < text.length) {
            val step =
                when {
                    isWordChar(text.codePointAt(i)) -> Character.charCount(text.codePointAt(i))
                    joins(text, start, i) -> 1
                    else -> maskStars(text, i)
                }
            if (step == 0) break
            i += step
        }
        val percent = i < text.length && text[i] == '%' && text[i - 1].isDigit()
        return if (percent) i + 1 else i
    }

    // Two or more stars directly before a digit belong to a masked number. The run is only
    // measured from its first star, so that a long run of stars is read once.
    private fun maskStars(
        text: String,
        at: Int,
    ): Int {
        if (text[at] != '*' || (at > 0 && text[at - 1] == '*')) return 0
        var end = at
        while (end < text.length && text[end] == '*') end++
        val masked = end - at > 1 && end < text.length && text[end].isDigit()
        return if (masked && !closedByStars(text, end)) end - at else 0
    }

    // `**338812**` is a number set off by stars, with nothing masked.
    private fun closedByStars(
        text: String,
        from: Int,
    ): Boolean {
        var end = from
        while (end < text.length && text[end].isDigit()) end++
        return text.startsWith("**", end)
    }

    private fun joins(
        text: String,
        start: Int,
        at: Int,
    ): Boolean {
        val before = text.getOrElse(at - 1) { ' ' }
        val after = text.getOrElse(at + 1) { ' ' }
        return when (text[at]) {
            ',', '.' -> before.isDigit() && after.isDigit()
            '\'' -> isLetterPart(before) && after.isLetter()
            '/' -> at - start == 1 && isAccountShortForm(text, at)
            else -> false
        }
    }

    private fun isLetterPart(char: Char): Boolean = char.isLetter() || Character.getType(char) in MARKS

    private fun isAccountShortForm(
        text: String,
        slash: Int,
    ): Boolean =
        text[slash - 1].lowercaseChar() == 'a' &&
            text.getOrElse(slash + 1) { ' ' }.lowercaseChar() == 'c' &&
            !isWordChar(text.getOrElse(slash + 2) { ' ' }.code)
}
