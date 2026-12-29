// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

// `500 rupay` is a spelling of rupees; `RuPay` also names a card and a way to pay with it.

private val NOT_AFTER = setOf("card", "ending", "no", "a/c", "कार्ड", "otp", "pin", "secure", "activate")
private val NOT_BEFORE =
    setOf("card", "cards", "platinum", "classic", "select", "global", "कार्ड", "otp", "paysecure", "secure")
private val MONEY_WORDS =
    (
        "account a/c khata khate khaate balance bal wallet bill payment bhugtan paid received credit credited " +
            "debit debited jama kata kate kati mila mile bheja bheje bhej diya diye nikala nikale spent " +
            "withdrawn transferred cashback refund recharge fee rent charge charges price off salary emi kist"
    ).split(' ').toSet()

internal val CODE_NOUNS =
    setOf("otp", "otps", "code", "codes", "pin", "password", "passcode", "dac", "ओटीपी", "कोड", "पिन", "पासवर्ड")
private const val SHORTEST_CODE = 4
private const val LONGEST_CODE = 8
private val CODE_LENGTHS = SHORTEST_CODE..LONGEST_CODE

/** Whether [written] has the shape of a code and one of the longer spellings stands [before] or [after] it. */
internal fun mayBeCode(
    written: String,
    before: String,
    after: String,
): Boolean {
    val shaped = written.length in CODE_LENGTHS && written.all(Char::isDigit)
    return shaped && listOf(before, after).any { it.trim(' ', '.', ':') in LONGER_SPELLINGS }
}

// A bound, so that a long run without a full stop is not read over and over.
private const val SENTENCE_REACH = 160
private const val ENDS = ".!?\n।"

/** Whether the word at [at] of [spans], which follows a number, spells rupees there. */
internal fun isRupay(
    text: String,
    spans: List<Span>,
    at: Int,
): Boolean {
    fun word(index: Int) = spans.getOrNull(index)?.let { text.substring(it.start, it.end) }.orEmpty()
    val beside = word(at - 2) in NOT_AFTER || word(at + 1) in NOT_BEFORE || word(at + 2) == "card"
    return word(at) == "rupay" && !beside && speaksOfMoney(text, spans[at])
}

private fun speaksOfMoney(
    text: String,
    marker: Span,
): Boolean {
    var start = marker.start
    while (start > 0 && marker.start - start < SENTENCE_REACH && text[start - 1] !in ENDS) start--
    var end = marker.end
    while (end < text.length && end - marker.end < SENTENCE_REACH && text[end] !in ENDS) end++
    return text.substring(start, end).split(' ', ',', ':', '-', '(', ')').any { it in MONEY_WORDS }
}

// What has happened to money, and the words that only do so when one of [DONE] follows.
private val MOVED_WORDS =
    "debited credited deposited received withdrawn spent deducted paid कटे कटा कटी निकाले निकाला निकाली kate kata kati"
        .split(' ')
        .toSet()
private val MOVING_WORDS = setOf("डेबिट", "क्रेडिट", "जमा", "कट", "debit", "credit", "jama")
private val DONE = "हुए हुआ हुई किए किया गए गया हो hue hua hui kiye kiya gaye gaya ho".split(' ').toSet()

// `डेबिट कर दिए गए` is done, `जमा कर दें` is asked for.
private val DID = setOf("कर", "kar")
private val DID_DONE = setOf("दिया", "दिए", "diya", "diye")

// These only say that what follows has happened.
private val HAS_BEEN = setOf("has", "have", "been")
private const val BESIDE_WORDS = 2
private const val BESIDE_REACH = 40

/**
 * Whether the amount between [from] and [to] is said to have moved, with no code word just before it:
 * `रू 5000 डेबिट हुए`. `जमा करने का ओटीपी` speaks of what is still to be done.
 */
internal fun isMovedMoney(
    text: String,
    from: Int,
    to: Int,
): Boolean {
    fun words(part: String) = part.split(' ', ',', ':', '-', '(', ')').filter { it.isNotEmpty() }
    val start = maxOf(0, from - BESIDE_REACH)
    val before = words(text.substring(start, from).takeLastWhile { it !in ENDS }).takeLast(BESIDE_WORDS)
    val rest = text.substring(to, minOf(text.length, to + BESIDE_REACH)).takeWhile { it !in ENDS }
    // Two words more, to see what follows the second.
    val after = words(rest).dropWhile { it in HAS_BEEN }.take(BESIDE_WORDS + 2)

    fun moved(
        list: List<String>,
        at: Int,
    ) = list[at] in MOVED_WORDS || (list[at] in MOVING_WORDS && isDone(list.getOrNull(at + 1), list.getOrNull(at + 2)))
    val said = before.indices.any { moved(before, it) } || after.indices.take(BESIDE_WORDS).any { moved(after, it) }
    return said && before.none { it in CODE_NOUNS }
}

private fun isDone(
    next: String?,
    afterNext: String?,
): Boolean = next == null || next in DONE || (next in DID && afterNext in DID_DONE)
