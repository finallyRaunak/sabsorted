// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.category.offerWording
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// What keeps a promotion's code from being offered as a one-time code.
private val SIGNS = Phrases("%", "coupon", "cashback", "discount")

// These count only in the sentence of the number, as an app or a letter may be offered anywhere.
private val SENTENCE_SIGNS = Phrases("win", "offer", "sale")
private val NOT_SIGNS = Phrases("offer letter", "job offer", "your offer")
private val OFF = Phrases("off")
private val AMOUNT = Phrases("₹")

/** The offer words of RULE-33, the same ones that sort a message under offers. */
internal fun hasOfferWording(text: MessageText): Boolean = offerWording(text) != null

/** A percentage, an amount with `off`, or a coupon, cashback or discount (RULE-58). */
internal fun hasOfferSignal(text: MessageText): Boolean = SIGNS.isIn(text) || (AMOUNT.isIn(text) && OFF.isIn(text))

/** The sentences that speak of winning, an offer or a sale. */
internal fun offerSentences(text: MessageText): Set<Int> {
    val excluded = NOT_SIGNS.all(text)
    return SENTENCE_SIGNS
        .all(text)
        .filter { word -> excluded.none { overlaps(it, word) } }
        .map { text.words[it.first].sentence }
        .toSet()
}

private fun overlaps(
    a: Match,
    b: Match,
): Boolean = a.first <= b.last && b.first <= a.last
