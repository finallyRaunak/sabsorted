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
        "पैक हो {gaya}",
        "पैक कर दिया",
        "pack ho {gaya}",
        "pack kar diya",
        "तय हो {gaya}",
        "tay ho {gaya}",
        "फ़िक्स हो {gaya}",
        "fix ho {gaya}",
        "place ho",
        "place {hua}",
        "place nahi",
        "place nahin",
        "प्लेस हो",
        "प्लेस नहीं",
    )

// Whole wordings: `ready` alone is too common to be a state, as in `get ready and order`.
private val READY =
    Phrases(
        "order is ready",
        "order ready hai",
        "order ready है",
        "order ready for pickup",
        "order taiyar hai",
        "ऑर्डर तैयार है",
        "ऑर्डर तैयार हो {gaya}",
        "return pickup is scheduled",
        "return pickup scheduled",
        "return pickup has been scheduled",
    )

// A friend has reports too, so these count from a business alone.
private val REPORT_READY =
    Phrases(
        "lab report is ready",
        "lab report ready",
        "test report is ready",
        "test report ready",
        "लैब रिपोर्ट तैयार",
        "जांच रिपोर्ट तैयार",
    )

// `बुक करें` asks the reader to book; nothing has been booked.
private val INVITATION = Phrases("बुक {karein}", "book {karein}")

internal fun findOrder(
    text: MessageText,
    sender: SenderKind,
): Match? {
    val person = sender == SenderKind.PHONE_NUMBER
    val whole = READY.first(text) ?: if (person) null else REPORT_READY.first(text)
    return whole ?: thingWithState(text, person)
}

private fun thingWithState(
    text: MessageText,
    person: Boolean,
): Match? {
    // A person speaking of a ticket is not a shop speaking of an order.
    val tickets = if (person) emptyList() else TICKET_THINGS.all(text)
    val things = (THINGS.all(text).filterNot { isNoOrder(text, it) } + tickets).sortedBy { it.first }
    if (things.isEmpty()) return null
    val invitations = INVITATION.all(text).map { it.first }.toSet()
    val states = STATES.all(text).filterNot { it.first in invitations }
    return nearestPair(things, states)?.takeIf { it.apart <= REACH }?.let { quoted(text, it) }
}
