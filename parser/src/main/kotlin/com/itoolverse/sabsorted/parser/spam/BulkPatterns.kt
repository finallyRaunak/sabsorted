// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The bulk selling patterns of RULE-40, one function for each row of its table. Each needs a link
// or a number to call.

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

internal val BULK_PATTERNS =
    listOf(
        SpamPattern(SpamFinding.BETTING, SELLING_STOPS, ::isBetting),
        SpamPattern(SpamFinding.LOANS_OR_CARDS, SELLING_STOPS, ::isLoanOrCard),
        SpamPattern(SpamFinding.PROPERTY, SELLING_STOPS, ::isProperty),
    )

// BULK-1
private val GAMES = Phrases("rummy", "casino", "betting", "satta", "teen patti", "सट्टा", "रमी")

// A card night with sweets has a bonus too: this name needs money or a link beside it.
private val TEEN_PATTI = Phrases("तीन पत्ती")
private val BONUS = Phrases("bonus", "बोनस", "win cash")
private val WIN = Phrases("win")
private val JOINING =
    Phrases(
        "play",
        "join",
        "register",
        "download",
        "deposit",
        "withdraw",
        "khelo",
        "khelein",
        "खेलें",
        "खेलो",
        "जुड़ें",
    )

private fun isBetting(input: PatternInput): Boolean {
    val text = input.text

    // `win-back` wins nothing.
    fun winsMoney() = input.hasAmount && WIN.all(text).any { text.words.getOrNull(it.last + 1)?.text != "back" }
    return input.hasLinkOrNumber &&
        (GAMES.isIn(text) || ((input.hasAmount || input.hasLink) && TEEN_PATTI.isIn(text))) &&
        JOINING.isIn(text) &&
        (BONUS.isIn(text) || winsMoney())
}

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

// Friends and bank staff say this of anybody's loan: it counts only from one who offers the loan, with a link.
private val APPLY_WHEN_OFFERED = Phrases("apply karo")
private val OFFERS_LOAN = Phrases("loan chahiye", "loan milega")
private val CAUTION = Phrases("beware", "fraud", "frauds", "सावधान", "savdhan", "savdhaan")
private val NOT_TO = setOf("mat", "मत", "not", "never", "nahi", "नहीं")

private fun isLoanOrCard(input: PatternInput): Boolean {
    val words = input.text.words
    return input.hasLinkOrNumber &&
        LOANS.isIn(input.text) &&
        !CAUTION.isIn(input.text) &&
        applyWordings(input).any {
            words.getOrNull(it.first - 1)?.text !in NOT_TO && words.getOrNull(it.last + 1)?.text !in NOT_TO
        }
}

private fun applyWordings(input: PatternInput): List<Match> {
    val offered = input.hasLink && OFFERS_LOAN.isIn(input.text)
    return APPLY.all(input.text) + if (offered) APPLY_WHEN_OFFERED.all(input.text) else emptyList()
}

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
private val PRICE_WORDS = setOf("off", "discount", "rate")
private val OTHER_BOOKINGS = setOf("cylinder", "gas", "hall", "resort", "hotel", "slot")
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

private val RENTING = Phrases("rent", "lease", "किराया", "किराये", "kiraya", "kiraye")
private const val SALE_GAP = 4

private fun isProperty(input: PatternInput): Boolean =
    input.hasLinkOrNumber &&
        input.hasAmount &&
        !RENTING.isIn(input.text) &&
        sellsProperty(input.text)

// A property word and the sale wording close together in one sentence, which books nothing else.
private fun sellsProperty(text: MessageText): Boolean {
    val other =
        text.words
            .filter { it.text in OTHER_BOOKINGS }
            .map { it.sentence }
            .toSet()
    return ON_SALE.all(text).any { sale ->
        val sentence = text.words[sale.first].sentence
        sentence !in other &&
            (sale.first - SALE_GAP - 1..sale.last + SALE_GAP + 1).any {
                text.words.getOrNull(it)?.sentence == sentence && namesProperty(text, it)
            }
    }
}

// `Flat 50% off`, `flat Rs 200` and `flat rate` are about prices, not homes.
private fun namesProperty(
    text: MessageText,
    at: Int,
): Boolean {
    val word = text.words[at].text
    val next = text.words.getOrNull(at + 1)
    val price =
        word in FLAT && next != null && (next.amount != null || next.text.endsWith('%') || next.text in PRICE_WORDS)
    return word in PROPERTIES && !price
}
