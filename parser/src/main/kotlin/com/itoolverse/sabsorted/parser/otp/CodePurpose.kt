// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.TextFolding

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

private val ACTIONS =
    Phrases(
        "pay",
        "payment",
        "log in",
        "login",
        "sign in",
        "signin",
        "verify",
        "verification",
        "register",
        "registration",
        "reset",
        "txn",
        "transaction",
        "delivery",
        "भुगतान",
        "लॉगिन",
        "सत्यापन",
        "पंजीकरण",
        "रजिस्टर",
        "रीसेट",
        "लेनदेन",
        "डिलीवरी",
        "bhugtan",
        "bhugtaan",
        "panjikaran",
        "lenden",
    )
private val STARTS = words("to for")
private val AFTER_WORDS = Phrases("के लिए", "ke liye")

// Words that begin what is no longer the purpose.
private val ENDS = words("is है hai valid expires do don't never please use enter")
private val NOT_NAMES = words("is है hai and or और aur to use enter share")
private val SKIPPED = words("your the a an आपका aapka apka")
private val NOT_BEFORE = ENDS + SKIPPED
private val LONG_NAMES = words("one वन")

private const val ACTION_REACH = 2
private const val WORDS_BEFORE = 5
private const val LONGEST_PURPOSE = 60
private const val LABEL_WORDS = 3

/** What the code is for, in the words of the message, or null (OTP-2). */
internal fun purposeOf(
    text: MessageText,
    code: Candidate,
    codeWords: CodeWords,
    codes: List<Candidate>,
): String? {
    val sentence = text.words[code.first].sentence
    val barred = BooleanArray(text.words.size)
    for (other in codes) for (at in other.first..other.last) barred[at] = true
    val named = BooleanArray(text.words.size)
    for (word in codeWords.all) for (at in word.match.first..word.match.last) named[at] = true
    val inSentence = text.words.indices.filter { text.words[it].sentence == sentence }
    return inSentence.firstNotNullOfOrNull { at ->
        val range =
            when {
                text.words[at].text in STARTS -> forward(text, at, barred)
                AFTER_WORDS.at(text, at) != null -> backward(text, at, barred, named)
                else -> null
            }
        range?.let { slice(text, it) }?.takeIf { found -> codes.none { it.value in found } }
    }
}

// `to pay Rs 100 at a shop`.
private fun forward(
    text: MessageText,
    start: Int,
    barred: BooleanArray,
): IntRange? {
    val stated = (start + 1..start + 1 + ACTION_REACH).any { ACTIONS.at(text, it) != null }
    var last = start
    // One word past the longest purpose is enough to know that it is too long.
    while (stated && fits(text, start, last) && goesOn(text, last + 1, barred)) last++
    return (start..last).takeIf { last > start }
}

private fun fits(
    text: MessageText,
    first: Int,
    last: Int,
): Boolean = text.words[last].end - text.words[first].start <= LONGEST_PURPOSE

private fun goesOn(
    text: MessageText,
    at: Int,
    barred: BooleanArray,
): Boolean {
    val word = text.words.getOrNull(at) ?: return false
    val gap = text.between(at - 1, at)
    val sameClause = word.sentence == text.words[at - 1].sentence && gap.none { it in CLAUSE_MARKS }
    return sameClause && !barred[at] && word.text !in ENDS
}

// `लॉगिन के लिए`: the purpose stands before these words.
private fun backward(
    text: MessageText,
    at: Int,
    barred: BooleanArray,
    named: BooleanArray,
): IntRange? {
    var first = at
    while (first > 0 && at - first < WORDS_BEFORE && goesOn(text, first, barred)) {
        val previous = first - 1
        if (barred[previous] || named[previous] || text.words[previous].text in NOT_BEFORE) break
        first = previous
    }
    val stated = (first until at).any { ACTIONS.at(text, it) != null }
    return (first..at + 1).takeIf { stated }
}

private fun slice(
    text: MessageText,
    range: IntRange,
): String? {
    val words = text.words
    val (start, end) = words[range.first].start to words[range.last].end
    return text.written(start, end).takeIf { end - start <= LONGEST_PURPOSE }
}

/** Up to three words before the code word that names [code], or null. */
internal fun labelOf(
    text: MessageText,
    code: Candidate,
    codeWords: CodeWords,
): String? {
    val word = codeWords.all.minByOrNull { distance(it.match, code) } ?: return null
    val match = word.match
    // `one time password` is one name; in `delivery otp` or `login code` the last word is the noun.
    val noun = if (text.words[match.first].text in LONG_NAMES) match.first else match.last
    val names = ArrayList<String>()
    var at = noun
    while (names.size < LABEL_WORDS && at > 0 && names(text, at - 1, code)) {
        at--
        if (text.words[at].text !in SKIPPED) names.add(text.words[at].cased)
    }
    return names.asReversed().joinToString(" ").ifEmpty { null }
}

private fun names(
    text: MessageText,
    at: Int,
    code: Candidate,
): Boolean {
    val word = text.words[at]
    val joined = word.sentence == text.words[at + 1].sentence && text.between(at, at + 1).all { it in " -" }
    val number = word.text.any { it in '0'..'9' }
    return joined && !number && word.text !in NOT_NAMES && at !in code.first..code.last
}

private fun distance(
    word: Match,
    code: Candidate,
): Int = maxOf(code.first - word.last - 1, word.first - code.last - 1, 0)

private const val CLAUSE_MARKS = ",:;()|\n"
