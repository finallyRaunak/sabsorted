// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Warning
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The ordinary messages listed under RULE-41. */
class RuleTableTest {
    @Test
    fun `none of the ordinary messages of the table matches a pattern`() {
        assertEquals(13, ORDINARY.size)
        val hit = ORDINARY.filter { (_, body) -> patternOf(body) != null }.map { it.first }
        assertEquals(emptyList<String>(), hit)
    }

    @Test
    fun `only the bank warning of the table carries a warning`() {
        val warned = ORDINARY.filter { (_, body) -> warningsOf(body).isNotEmpty() }.map { it.first }
        assertEquals(listOf("bank-warning"), warned)
        assertEquals(setOf(Warning.SENDER_MISMATCH), warningsOf(ORDINARY[1].second))
    }

    private companion object {
        val ORDINARY =
            listOf(
                "bank-branch" to
                    "Nila Bank: your new debit card is at MG Road branch. Call +91 55500 00005.",
                "bank-warning" to
                    "Nila Bank: your account may be frozen if KYC is not updated. Please visit your branch.",
                "government" to
                    "Ward 12 office: property tax camp on Sunday. Bring your last receipt.",
                "driver" to
                    "Dakiya Express: I am at your gate with your parcel. Call +91 55500 00002.",
                "school-fee" to
                    "Green Hill School: no bus tomorrow. Term fee is due on 5 Jan. Office +91 55500 00003.",
                "clinic" to
                    "Dr Sen's clinic: appointment confirmed for 29 Dec, 10:30. Fr" +
                    "ee sugar check this week. Call +91 55500 00004.",
                "new-number" to
                    "Rohan here, new number. You won the bet, I owe you Rs 500!",
                "office" to
                    "Team, work from home tomorrow. Join: https://meet.example.com/abc",
                "school-card" to
                    "Your ward's ID card is ready. School closed Friday. Office +91 55500 00003",
                "employer" to
                    "Please send your bank account details before we close payroll. Call +91 55500 00006",
                "quiz" to
                    "Your daughter won the Rs 500 quiz prize! Call me +91 55500 00007",
                "society" to
                    "Power cut Sunday 10-2 for meter work. Bill queries: call +91 55500 00008",
                "workman" to
                    "Work in your flat starting Monday, Rs 500 per visit. Call +91 55500 00009",
            )
    }
}
