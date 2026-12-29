// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import java.text.Normalizer

/** Makes the working copy of RULE-5 and RULE-53. */
internal object TextFolding {
    private const val NUKTA = 0x093C
    private const val VERTICAL_TAB = 0x0B
    private const val FORM_FEED = 0x0C
    private const val NEXT_LINE = 0x0085
    private const val LINE_SEPARATOR = 0x2028
    private const val PARAGRAPH_SEPARATOR = 0x2029
    private val LINE_BREAKS =
        setOf('\n'.code, '\r'.code, VERTICAL_TAB, FORM_FEED, NEXT_LINE, LINE_SEPARATOR, PARAGRAPH_SEPARATOR)

    // The letters that NFC joins with a nukta, chandrabindu and the two curly apostrophes.
    private val REPLACED =
        mapOf(
            '\u0929' to '\u0928',
            '\u0931' to '\u0930',
            '\u0934' to '\u0933',
            '\u0901' to '\u0902',
            '\u2018' to '\'',
            '\u2019' to '\'',
        ).entries.associate { (from, to) -> from.code to to.code }

    const val NUKTA_MARK = '\u093C'

    /**
     * The copy with its capitals. Lines end in one `\n`, other runs of space are one space.
     * [nuktas] takes the offsets in the copy where a nukta was left out.
     */
    fun fold(
        body: String,
        nuktas: MutableList<Int>? = null,
    ): String {
        val normal = Normalizer.normalize(clean(body), Normalizer.Form.NFC)
        val out = StringBuilder(normal.length)
        var gap: Char? = null
        var i = 0
        while (i < normal.length) {
            val code = normal.codePointAt(i)
            i += Character.charCount(code)
            if (code == '\n'.code) {
                gap = '\n'
            } else if (isSpace(code)) {
                gap = gap ?: ' '
            } else if (code == NUKTA) {
                nuktas?.add(out.length)
            } else {
                if (gap != null && out.isNotEmpty()) out.append(gap)
                gap = null
                out.appendCodePoint(mapped(code))
            }
        }
        return out.toString()
    }

    /** Lower case char by char, so that offsets stay the same as in [cased]. */
    fun lower(cased: String): String = String(CharArray(cased.length) { cased[it].lowercaseChar() })

    fun isSpace(code: Int): Boolean = Character.isWhitespace(code) || Character.isSpaceChar(code)

    private fun mapped(code: Int): Int =
        if (Character.getType(code) == Character.DECIMAL_DIGIT_NUMBER.toInt()) {
            '0'.code + Character.digit(code, DECIMAL)
        } else {
            REPLACED[code] ?: code
        }

    // Drops invisible characters before normalising, so that they cannot keep two characters apart.
    private fun clean(body: String): String {
        val out = StringBuilder(body.length)
        var i = 0
        while (i < body.length) {
            val code = body.codePointAt(i)
            i += Character.charCount(code)
            val type = Character.getType(code)
            when {
                code in LINE_BREAKS -> out.append('\n')
                isSpace(code) || type == Character.SURROGATE.toInt() -> out.append(' ')
                type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt() -> Unit
                else -> out.appendCodePoint(code)
            }
        }
        return out.toString()
    }

    private const val DECIMAL = 10
}
