// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.TextFolding

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

// Where a number stands in its message: by the code words, and in its own sentence.

// After these a number in a sentence of its own stands like a code, and these may follow one that begins it.
private val LEADING = words("use enter is")
private val FOLLOWING = words("is for to as valid do never don't kisi किसी isse इसे")

// `enter` follows the number in Hindi and Hinglish.
// `OTP No: 4821`, `code is: 4821`.
private val LABEL_TAILS = words("no number is hai है")

// Labels that speak of proving who you are. They are no code words of their own.
private val PROVING =
    Phrases(
        "verification",
        "verify",
        "login",
        "log in",
        "log-in",
        "sign in",
        "sign-in",
        "authentication",
        "access",
        "activation",
        "registration",
        "password",
        "सत्यापन",
        "वेरिफिकेशन",
        "लॉगिन",
        "लॉग इन",
        "साइन इन",
        "पासवर्ड",
        "पंजीकरण",
    )
private const val LONGEST_PROOF = 2

private val ENTER_AFTER = Phrases("डाल~", "दर्ज", "daal~", "dal~")

internal fun MessageText.beginsSentence(code: Candidate): Boolean =
    code.first == 0 || words[code.first - 1].sentence != words[code.first].sentence

// Alone in its sentence or line, at its start before `is` or `for`, or after `use`, `is` or a colon.
// With [byProof], for a message with a strong word, a label of proof may stand before the colon.
internal fun MessageText.standsAlone(
    code: Candidate,
    codeWords: List<CodeWord>,
    byProof: Boolean = false,
): Boolean {
    val next = words.getOrNull(code.last + 1)?.takeIf { it.sentence == words[code.first].sentence }
    val colon = code.first > 0 && (afterOwnColon(code, codeWords) || (byProof && afterProof(code)))
    val placed =
        if (beginsSentence(code)) {
            next == null || next.text in FOLLOWING
        } else {
            words[code.first - 1].text in LEADING
        }
    return placed || colon || ENTER_AFTER.at(this, code.last + 1) != null
}

// `Terminal: 612233` is what its label says. A colon counts after a code word, or with nothing before it
// on the line of the number.
private fun MessageText.afterOwnColon(
    code: Candidate,
    codeWords: List<CodeWord>,
): Boolean {
    val gap = between(code.first - 1, code.first)
    if (':' !in gap) return false
    var label = code.first - 1
    if (words[label].text in LABEL_TAILS) label--
    return '\n' in gap || codeWords.any { it.match.last == label }
}

// `Verification: 482915`, but not `Verification desk: 612233` or `Registration no: 612233`.
internal fun MessageText.afterProof(code: Candidate): Boolean {
    if (code.first == 0 || ':' !in between(code.first - 1, code.first)) return false
    var label = code.first - 1
    if (words[label].text in LINK_WORDS) label--
    return (label downTo label - LONGEST_PROOF + 1).any { PROVING.at(this, it)?.last == label }
}

/** The words between the candidate and the code word. */
internal fun gap(
    code: Candidate,
    word: CodeWord,
): Int = maxOf(code.first - word.match.last - 1, word.match.first - code.last - 1, 0)

// The code words on either side of the candidate. They never overlap, so no others can be nearer.
internal fun around(
    list: List<CodeWord>,
    code: Candidate,
): List<CodeWord> {
    val found = list.binarySearch { if (it.match.first <= code.first) -1 else 1 }
    val next = -found - 1
    return listOfNotNull(list.getOrNull(next - 1), list.getOrNull(next))
}

/** The number nearest to a code word that counts for it; a plain number before any other. */
internal fun nearest(
    numbers: List<Candidate>,
    codeWords: List<CodeWord>,
    counts: (Candidate, CodeWord) -> Boolean,
): Candidate? {
    val reached =
        numbers.mapNotNull { code ->
            val near = around(codeWords, code).filter { counts(code, it) }
            near.minOfOrNull { gap(code, it) }?.let { code to it }
        }
    return reached.minWithOrNull(compareBy({ !it.first.shape.plain }, { it.second }))?.first
}
