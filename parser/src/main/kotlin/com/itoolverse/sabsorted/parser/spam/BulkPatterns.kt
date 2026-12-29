// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The bulk selling patterns of RULE-40, one function for each row of its table. Each needs a link
// or a number to call.

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

internal val BULK_PATTERNS =
    listOf(
        SpamPattern(SpamFinding.BETTING, ::isBetting),
        SpamPattern(SpamFinding.LOANS_OR_CARDS, ::isLoanOrCard),
        SpamPattern(SpamFinding.PROPERTY, ::isProperty),
    )

// BULK-1
private val GAMES = Phrases("rummy", "casino", "betting", "satta", "teen patti", "सट्टा", "रमी")
private val BONUS = Phrases("bonus", "बोनस", "win cash")
private val WIN = Phrases("win")

private fun isBetting(input: PatternInput): Boolean =
    input.hasLinkOrNumber &&
        GAMES.isIn(input.text) &&
        (BONUS.isIn(input.text) || (input.hasAmount && WIN.isIn(input.text)))

// BULK-2
private val LOANS =
    Phrases(
        "instant loan",
        "instant personal loan",
        "pre-approved loan",
        "pre-approved personal loan",
        "pre-approved credit card",
        "तुरंत लोन",
        "turant loan",
    )
private val APPLY = Phrases("apply now", "अभी अप्लाई", "apply karein")

private fun isLoanOrCard(input: PatternInput): Boolean =
    input.hasLinkOrNumber && LOANS.isIn(input.text) && (input.hasLink || APPLY.isIn(input.text))

// BULK-3
private val PROPERTIES =
    setOf("plot", "plots", "flat", "flats", "bhk", "bhks", "villa", "villas") +
        listOf("प्लॉट", "प्लॉटों", "फ़्लैट", "फ़्लैटों").map {
            MessageText
                .of(it)
                .words
                .single()
                .text
        }
private val FLAT =
    MessageText
        .of("flat फ़्लैट")
        .words
        .map { it.text }
        .toSet()
private val PRICE_CUT = setOf("off", "discount")
private val ON_SALE =
    Phrases(
        "flats for sale",
        "plots for sale",
        "villas for sale",
        "booking open",
        "bookings open",
        "booking chalu",
        "बुकिंग शुरू",
        "बिक्री शुरू",
    )

private fun isProperty(input: PatternInput): Boolean =
    input.hasLinkOrNumber &&
        input.hasAmount &&
        ON_SALE.isIn(input.text) &&
        input.text.words.indices
            .any { namesProperty(input.text, it) }

// `Flat 50% off` and `flat Rs 200` are price cuts, not homes.
private fun namesProperty(
    text: MessageText,
    at: Int,
): Boolean {
    val word = text.words[at].text
    val next = text.words.getOrNull(at + 1)
    val priceCut =
        word in FLAT && next != null && (next.amount != null || next.text.endsWith('%') || next.text in PRICE_CUT)
    return word in PROPERTIES && !priceCut
}
