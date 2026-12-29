// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The words that the reason of a code quotes: how it was found is the code finder's own business.

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.otp.ACT_VERBS
import com.itoolverse.sabsorted.parser.otp.CodeWords
import com.itoolverse.sabsorted.parser.otp.USE
import com.itoolverse.sabsorted.parser.otp.VERIFY_HINDI
import com.itoolverse.sabsorted.parser.otp.VERIFY_VERBS
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.wordsBetween

/**
 * The code word nearest the first code. A form such as `use N to verify` has none, so the word that says
 * what to do with the number is quoted. Null when there is neither.
 */
internal fun codeWords(found: Findings): String? {
    val text = found.text
    val value =
        found.codes.codes
            .first()
            .value
    val at = text.words.indexOfFirst { value in it.cased }
    val named = CodeWords(text).all.filterNot { it.warned }.map { it.match }
    val nearest = if (at < 0) named.firstOrNull() else named.minByOrNull { wordsBetween(it, Match(at, at)) }
    return (nearest ?: useWord(text, at))?.let { quote(text, it) }
}

private fun useWord(
    text: MessageText,
    code: Int,
): Match? {
    val sentence = text.words.getOrNull(code)?.sentence

    fun first(matches: List<Match>): Match? =
        matches.firstOrNull {
            sentence == null || text.words[it.first].sentence == sentence
        }
    return first(VERIFY_VERBS.all(text))
        ?: first(ACT_VERBS.all(text))
        // `सत्यापन के लिए` means "to verify": the first word names it.
        ?: first(VERIFY_HINDI.all(text))?.let { Match(it.first, it.first) }
        ?: first(USE.all(text))
}
