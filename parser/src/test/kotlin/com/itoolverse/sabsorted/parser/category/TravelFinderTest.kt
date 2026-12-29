// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TravelFinderTest {
    private fun find(body: String) = findTravel(MessageText.of(body))

    private fun travel(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertNotNull(find(body), "case $case") }

    private fun none(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertNull(find(body), "case $case") }

    @Test
    fun `a pnr is enough`() {
        travel("PNR 0000", "Safar Rail: ticket confirm ho gaya, coach B2 seat 14, PNR 0000.")
    }

    @Test
    fun `a train or flight with a journey word is travel`() {
        val journey =
            listOf(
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
                "टिकट",
                "टिकटें",
                "सीट",
                "प्लेटफ़ॉर्म",
                "रवाना",
            )
        travel(*journey.map { "Your flight $it" }.toTypedArray())
        travel(
            *listOf("train", "trains", "flights", "ट्रेन", "ट्रेनें", "फ़्लाइट").map { "$it delayed" }.toTypedArray(),
        )
        none("Bhai kal station pahunch jaana, train late nahi hogi.")
    }

    @Test
    fun `a bus or cab needs a ticket or a seat`() {
        travel(*listOf("bus", "buses", "cab", "coach", "बस", "बसें", "बसों").map { "$it seat" }.toTypedArray())
        travel(*listOf("ticket", "tickets", "seats", "टिकट", "सीटें").map { "bus $it" }.toTypedArray())
        none("School bus cancelled tomorrow", "Cab is delayed")
    }

    @Test
    fun `a ticket needs a seat number or a time with a departure`() {
        travel(
            "Ticket seat 14",
            "Tickets: seats no. 23A",
            "टिकट सीट नंबर 14",
            "Ticket, seat #14",
            "Ticket, seat number: 14",
            "Ticket departs 06:40",
            "Ticket dep 6:40 pm",
            "Your ticket: boarding at 18:25",
            "टिकट: प्रस्थान 18:25",
            "टिकट: रवाना 18:25",
            "Ticket departure 18:25",
        )
        none("Ticket raised, we will call", "Movie ticket for the 18:25 show", "Ticket seats from Rs 200")
    }
}
