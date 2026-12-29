// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// RULE-32.
private const val REACH = 8

private val THINGS =
    Phrases("order", "orders", "booking", "appointment", "reservation", "ऑर्डर", "बुकिंग", "अपॉइंटमेंट")
private val TICKET_THINGS = Phrases("ticket", "tickets", "टिकट~")
private val STATES =
    Phrases(
        "placed",
        "confirmed",
        "received",
        "cancelled",
        "scheduled",
        "rescheduled",
        "packed",
        "return",
        "pickup",
        "booked",
        "बुक",
        "book {hua}",
        "book ho",
        "मिल {gaya}",
        "पक्का",
        "पक्की",
        "पक्के",
        "कन्फ़र्म",
        "रद्द",
        "confirm ho",
        "confirm {hua}",
        "cancel ho",
        "cancel {hua}",
    )

// `बुक करें` asks the reader to book; nothing has been booked.
private val INVITATION = Phrases("बुक {karein}", "book {karein}")

internal fun findOrder(
    text: MessageText,
    sender: SenderKind,
): Match? {
    // A person speaking of a ticket is not a shop speaking of an order.
    val tickets = if (sender == SenderKind.PHONE_NUMBER) emptyList() else TICKET_THINGS.all(text)
    val things = (THINGS.all(text).filterNot { isPurpose(text, it) } + tickets).sortedBy { it.first }
    if (things.isEmpty()) return null
    val invitations = INVITATION.all(text).map { it.first }.toSet()
    val states = STATES.all(text).filterNot { it.first in invitations }
    return nearestPair(things, states)?.takeIf { it.apart <= REACH }?.let { quoted(text, it) }
}
