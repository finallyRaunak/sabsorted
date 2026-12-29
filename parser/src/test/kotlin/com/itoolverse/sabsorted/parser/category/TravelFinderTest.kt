// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TravelFinderTest {
    private fun find(
        body: String,
        sender: SenderKind = SenderKind.BUSINESS_HEADER,
    ) = findTravel(MessageText.of(body), sender)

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

    @Test
    fun `from a phone number only a pnr with its number counts`() {
        val talk =
            listOf(
                "Gate band hai, train se aaunga",
                "Coach said keep your seat",
                "Bus me seat nahi mili",
                "Ticket departs 06:40",
                "Ticket raised. Seat 14 is broken",
                "PNR bhej do",
            )
        talk.forEachIndexed { case, body -> assertNull(find(body, SenderKind.PHONE_NUMBER), "case $case") }
        assertNotNull(find("PNR: DX40817, coach B2", SenderKind.PHONE_NUMBER))
    }

    @Test
    fun `the quoted words run from the first that decides to the second`() {
        val body = "Your flight to Test Pur is delayed"
        val match = requireNotNull(find(body))
        assertEquals(1 to 6, match.first to match.last)
        val apart = requireNotNull(find("Your flight. It is delayed"))
        assertEquals(4 to 4, apart.first to apart.last)
        val person = requireNotNull(find("PNR: DX40817", SenderKind.PHONE_NUMBER))
        assertEquals(0 to 1, person.first to person.last)
    }

    @Test
    fun `from a phone number a ticket with its seat number counts`() {
        val told = listOf("Bus ticket: seat 14, Demo Nagar", "Tickets seats no 23A", "टिकट सीट नंबर 14")
        told.forEachIndexed { case, body -> assertNotNull(find(body, SenderKind.PHONE_NUMBER), "case $case") }
    }
}
