// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.timesIn

// RULE-30.
private val PNR = Phrases("pnr")
private val RAIL_OR_AIR = Phrases("train", "trains", "flight", "flights", "ट्रेन~", "फ़्लाइट")
private val JOURNEY_WORDS =
    Phrases(
        "ticket",
        "tickets",
        "booking",
        "seat",
        "seats",
        "berth",
        "boarding",
        "departure",
        "departs",
        "platform",
        "gate",
        "check-in",
        "delayed",
        "cancelled",
        "cancel",
        "rescheduled",
        "delay",
        "radd",
        "रद्द",
        "कैंसिल",
        "देरी",
        "टिकट~",
        "सीट~",
        "प्लेटफ़ॉर्म",
        "रवाना",
    )
private val TRAINERS = setOf("we", "i")
private val TRAINED = setOf("your", "our", "staff", "team")
private val ROAD = Phrases("bus", "buses", "cab", "coach", "बस", "बसें", "बसों")
private val TICKET_OR_SEAT = Phrases("ticket", "tickets", "seat", "seats", "टिकट~", "सीट~")
private val TICKETS = Phrases("ticket", "tickets", "टिकट~")
private val SEATS = Phrases("seat", "seats", "सीट~")
private val NUMBER_LABELS = setOf("no", "number", "नंबर")
private val LEAVING = Phrases("departs", "departure", "dep", "boarding", "प्रस्थान", "रवाना")

internal fun findTravel(
    text: MessageText,
    sender: SenderKind,
): Match? {
    // People talk of trains and seats; a PNR or a ticket with its seat number is told apart from that.
    if (sender == SenderKind.PHONE_NUMBER) return numberedPnr(text) ?: seatedTicket(text)
    return PNR.first(text)
        ?: together(text, RAIL_OR_AIR, JOURNEY_WORDS)
        ?: together(text, ROAD, TICKET_OR_SEAT)
        ?: ticket(text)
}

private fun numberedPnr(text: MessageText): Match? =
    PNR.all(text).firstNotNullOfOrNull { pnr -> referenceEnd(text, pnr.last)?.let { Match(pnr.first, it) } }

private fun seatedTicket(text: MessageText): Match? {
    val seats = SEATS.all(text).mapNotNull { seatNumber(text, it) }
    return nearestPair(TICKETS.all(text), seats) { sameSentence(text, it) }?.let { quoted(text, it) }
}

private fun together(
    text: MessageText,
    vehicles: Phrases,
    words: Phrases,
): Match? {
    val carriers = vehicles.all(text).filterNot { isTraining(text, it.first) }
    return nearestPair(carriers, words.all(text))?.let { quoted(text, it) }
}

// `train your staff` and `we train you` run on no rails; `we hope train 12951` does.
private fun isTraining(
    text: MessageText,
    at: Int,
): Boolean {
    fun word(index: Int) =
        text.words
            .getOrNull(index)
            ?.takeIf { it.sentence == text.words[at].sentence }
            ?.text
    val next = word(at + 1)
    val numbered = next != null && next.any { it.isDigit() }
    // A comma or a stop between them parts the train from what follows it.
    val trained = next in TRAINED && text.between(at, at + 1).isBlank()
    return word(at) == "train" && (trained || (word(at - 1) in TRAINERS && !numbered))
}

// A ticket alone may be for a film or a complaint: it needs a seat number or a departure time.
private fun ticket(text: MessageText): Match? {
    val tickets = TICKETS.all(text)
    if (tickets.isEmpty()) return null
    val seats = SEATS.all(text).mapNotNull { seatNumber(text, it) }
    val leaving = if (timesIn(text).isEmpty()) emptyList() else LEAVING.all(text)
    return (nearestPair(tickets, seats) ?: nearestPair(tickets, leaving))?.let { quoted(text, it) }
}

// The seat word with its number. `#` and `:` are not words, so only a label may stand between.
private fun seatNumber(
    text: MessageText,
    seat: Match,
): Match? {
    var at = seat.last + 1
    if (text.words.getOrNull(at)?.text in NUMBER_LABELS) at++
    val number = text.words.getOrNull(at) ?: return null
    val isNumber = number.amount == null && !number.text.endsWith('%') && number.text.any { it.isDigit() }
    return if (isNumber) Match(seat.first, at) else null
}
