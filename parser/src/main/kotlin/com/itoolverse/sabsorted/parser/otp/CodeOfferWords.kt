// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.wordsBetween

// The offer wording of RULE-33, which keeps a promotion's code from being offered as a one-time code.
private val ALONE =
    Phrases(
        "% off",
        "discount",
        "cashback",
        "कैशबैक",
        "coupon",
        "promo code",
        "buy 1 get 1",
        "for the price of",
        "pre-approved",
    )
private val FREE = Phrases("free", "मुफ़्त", "muft")
private val TAKE = Phrases("get", "buy", "पाएं", "पाओ", "पाइए", "paayein", "payein", "pao")
private val NEEDS_SIGNAL = Phrases("use code", "offer", "sale", "deal", "ऑफ़र", "सेल", "छूट", "chhoot", "chhut")
private val NOT_OFFERS = Phrases("offer letter", "job offer", "offer you the", "sale deed", "offer code")
private val SIGNALS =
    Phrases(
        "%",
        "₹",
        "coupon",
        "apply now",
        "shop now",
        "buy now",
        "last day",
        "ends today",
        "today only",
        "limited period",
        "valid till",
        "अभी खरीद~",
        "आज आखिरी दिन",
        "aaj aakhri din",
    )
private val SIGNS = Phrases("%", "coupon", "cashback", "discount")

// These count only in the sentence of the number, as an app or a letter may be offered anywhere.
private val SENTENCE_SIGNS = Phrases("win", "offer", "sale")
private val NOT_SIGNS = Phrases("offer letter", "job offer", "your offer")
private val FLAT = Phrases("flat")
private val OFF = Phrases("off")
private val AMOUNT = Phrases("₹")
private const val FREE_REACH = 4

internal fun hasOfferWording(text: MessageText): Boolean {
    if (ALONE.isIn(text) || flatOff(text) || freeToTake(text)) return true
    val excluded = NOT_OFFERS.all(text)
    val worded = NEEDS_SIGNAL.all(text).any { word -> excluded.none { overlaps(it, word) } }
    return worded && SIGNALS.isIn(text)
}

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

private fun flatOff(text: MessageText): Boolean = FLAT.isIn(text) && AMOUNT.isIn(text) && OFF.isIn(text)

private fun freeToTake(text: MessageText): Boolean {
    val takes = TAKE.all(text)
    return FREE.all(text).any { free -> takes.any { wordsBetween(free, it) <= FREE_REACH } }
}

private fun overlaps(
    a: Match,
    b: Match,
): Boolean = a.first <= b.last && b.first <= a.last
