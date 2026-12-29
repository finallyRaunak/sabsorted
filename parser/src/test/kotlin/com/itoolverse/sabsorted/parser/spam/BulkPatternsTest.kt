// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BulkPatternsTest {
    @Test
    fun `betting is found`() =
        matches(
            SpamFinding.BETTING,
            "Play rummy, get a bonus: https://play.example/r",
            "Casino night, play and win Rs 5,000. Call ${phoneSender(n = 1)}",
            "तीन पत्ती नहीं, रमी खेलें और बोनस पाएं https://play.example/r",
            "Teen patti khelo, win cash. https://play.example/r",
        )

    @Test
    fun `a near miss of betting is left alone`() =
        noMatch(
            "Rummy at my place tonight. Call ${phoneSender(n = 1)}",
            "Play rummy and get a bonus.",
            "Win Rs 500 in the quiz. Call ${phoneSender(n = 1)}",
        )

    @Test
    fun `loans and cards are found`() =
        matches(
            SpamFinding.LOANS_OR_CARDS,
            "Instant personal loan up to 5 lakh. Apply now ${phoneSender(n = 1)}",
            "Your pre-approved credit card is waiting, apply now https://card.example/a",
            "तुरंत लोन पाएं, अभी अप्लाई करें ${phoneSender(n = 1)}",
            "Turant loan chahiye. Apply karein https://loan.example/a",
        )

    @Test
    fun `a near miss of loans and cards is left alone`() =
        noMatch(
            "Instant loan is not something we give. Call ${phoneSender(n = 1)}",
            "Apply now for the post of clerk. Call ${phoneSender(n = 1)}",
            "Instant loan, apply now.",
        )

    @Test
    fun `property sales are found`() =
        matches(
            SpamFinding.PROPERTY,
            "2 BHK flats for sale from Rs 45 lakh. Call ${phoneSender(n = 1)}",
            "Plots near the highway, booking open at ₹9 lakh: https://land.example/p",
            "प्लॉट की बुकिंग शुरू, ₹5 लाख से। ${phoneSender(n = 1)}",
            "Villa booking chalu hai, Rs 80 lakh se. Call ${phoneSender(n = 1)}",
            "फ़्लैट की बिक्री शुरू ₹20 लाख ${phoneSender(n = 1)}",
        )

    @Test
    fun `a near miss of a property sale is left alone`() =
        noMatch(
            "Work in your flat starting Monday, Rs 500 per visit. Call ${phoneSender(n = 1)}",
            "2 BHK flats for sale. Call ${phoneSender(n = 1)}",
            "Flats for sale from Rs 45 lakh.",
            "Flat 30% off, booking open. Rs 99. Call ${phoneSender(n = 1)}",
            "Flat Rs 200 off, bookings open. Call ${phoneSender(n = 1)}",
        )

    @Test
    fun `each bulk finding is stored with the bulk reason`() {
        listOf(SpamFinding.BETTING, SpamFinding.LOANS_OR_CARDS, SpamFinding.PROPERTY).forEach {
            assertEquals(Reason.SPAM_BULK_NUMBER, SpamHit(it).reason, it.name)
        }
    }
}
