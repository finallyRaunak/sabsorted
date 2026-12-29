// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// RULE-33.
private const val FREE_REACH = 4

private val ENOUGH_ALONE =
    Phrases(
        "% off",
        "discount",
        "cashback",
        "कैशबैक",
        "coupon",
        "promo code",
        "buy 1 get 1",
        "for the price of",
        "flat ₹ off",
        "₹ flat off",
        "pre-approved",
    )
private val FREE = Phrases("free", "मुफ़्त", "muft")
private val GETTING = Phrases("get", "buy", "पाएं", "पाओ", "पाइए", "paayein", "payein", "pao")
private val NEEDS_SIGNAL = Phrases("use code", "offer", "sale", "deal", "ऑफ़र", "सेल", "छूट", "chhoot", "chhut")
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

// Jobs and land, where `offer` and `sale` sell nothing to the reader.
private val OTHER_SENSES = Phrases("offer letter", "job offer", "offer you the", "sale deed", "offer code")

internal fun findOffer(text: MessageText): Match? = ENOUGH_ALONE.first(text) ?: free(text) ?: withSignal(text)

private fun free(text: MessageText): Match? =
    nearestPair(FREE.all(text), GETTING.all(text))
        ?.takeIf { it.apart <= FREE_REACH && sameSentence(text, it) }
        ?.let { quoted(text, it) }

private fun withSignal(text: MessageText): Match? {
    val excluded = OTHER_SENSES.all(text).flatMap { it.first..it.last }.toSet()
    val words = NEEDS_SIGNAL.all(text).filterNot { it.first in excluded }
    // The word that names the offer is what is quoted, so it is the second of the pair.
    return nearestPair(SIGNALS.all(text), words)?.let { quoted(text, it) }
}

private fun sameSentence(
    text: MessageText,
    pair: WordPair,
): Boolean = text.words[pair.thing.first].sentence == text.words[pair.state.first].sentence
