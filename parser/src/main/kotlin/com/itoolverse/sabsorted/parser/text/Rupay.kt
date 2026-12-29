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
