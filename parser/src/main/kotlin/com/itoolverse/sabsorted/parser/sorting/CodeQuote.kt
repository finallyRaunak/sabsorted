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
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.wordsBetween

// Telling someone to share a code is no use of it, and the warning not to share it is worse to quote.
private val SHARING = Phrases("share", "साझा", "शेयर", "बता~", "bata~")

/**
 * The code word nearest the first code that is not a warning. A form such as `use N to verify` has none,
 * so the word that says what to do with the number comes next, then a code word of a warning, then
 * another word of use. Null when there is none of these.
 */
internal fun codeWords(found: Findings): String? {
    val text = found.text
    val value =
        found.codes.codes
            .first()
            .value
    val at = text.words.indexOfFirst { value in it.cased }
    val named = CodeWords(text).all

    fun nearest(warned: Boolean): Match? {
        val matches = named.filter { it.warned == warned }.map { it.match }
        return matches.minByOrNull { if (at < 0) 0 else wordsBetween(it, Match(at, at)) }
    }
    // `Do not share OTP 4821`: the word that names the code says more than a verb further on.
    val beside = named.map { it.match }.firstOrNull { at > 0 && it.last == at - 1 }
    val words =
        nearest(warned = false) ?: beside ?: verb(text, at) ?: nearest(warned = true) ?: otherUseWord(text, at)
    return words?.let { quote(text, it) }
}

private fun verb(
    text: MessageText,
    code: Int,
): Match? =
    inSentence(text, code, VERIFY_VERBS.all(text))
        ?: inSentence(text, code, ACT_VERBS.all(text))
        // `सत्यापन के लिए` means "to verify": the first word names it.
        ?: inSentence(text, code, VERIFY_HINDI.all(text))?.let { Match(it.first, it.first) }

private fun otherUseWord(
    text: MessageText,
    code: Int,
): Match? = inSentence(text, code, USE.all(text).filter { SHARING.at(text, it.first) == null })

private fun inSentence(
    text: MessageText,
    code: Int,
    matches: List<Match>,
): Match? {
    val sentence = text.words.getOrNull(code)?.sentence
    return matches.firstOrNull { sentence == null || text.words[it.first].sentence == sentence }
}
