// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WarningFinderTest {
    private val both = setOf(Warning.SENDER_MISMATCH, Warning.SUSPICIOUS_LINK)
    private val mismatch = setOf(Warning.SENDER_MISMATCH)
    private val none = emptySet<Warning>()

    private fun expect(
        warnings: Set<Warning>,
        vararg bodies: String,
        namesBrand: Boolean = false,
    ) = bodies.forEachIndexed { case, body ->
        assertEquals(warnings, warningsOf(body, namesBrand = namesBrand), "case $case")
    }

    @Test
    fun `an institution phrase with a link is a mismatch`() =
        expect(
            both,
            "Dear customer, see https://nila.example/a",
            "Your bank statement: https://nila.example/a",
            "प्रिय ग्राहक, देखें https://nila.example/a",
            "Aapka khata dekhein https://nila.example/a",
        )

    @Test
    fun `an institution phrase with money moved is a mismatch`() =
        expect(mismatch, "Dear customer, Rs 500 debited from a/c XX1234.")

    @Test
    fun `an institution phrase with a request for a secret is a mismatch`() =
        expect(
            mismatch,
            "Dear customer, share your OTP with our officer.",
            "Your card is due for renewal. Tell us the CVV.",
            "प्रिय ग्राहक, अपना OTP बताएं।",
            "Aapka account verify karna hai, OTP bhejein nahi to dikkat hogi. Password bataiye.",
            "Aapka account hai to PIN bata do.",
        )

    @Test
    fun `a warning not to share a secret is no request`() =
        expect(
            none,
            "Dear customer, never share your OTP with anyone.",
            "Your card PIN is secret. Do not tell it to anyone.",
            "प्रिय ग्राहक, अपना OTP किसी को न बताएं।",
            "Aapka account safe rakhein, OTP share mat karein.",
        )

    @Test
    fun `an institution phrase with a threat word is a mismatch`() =
        expect(
            mismatch,
            "Your account may be frozen. Visit the branch.",
            "Dear customer, your KYC will expire soon.",
            "आपका खाता बंद हो सकता है।",
        )

    @Test
    fun `an institution phrase alone is nothing`() =
        expect(
            none,
            "Dear customer, the branch is closed on Sunday.",
            "Your card is at the branch. Call ${phoneSender(n = 1)}",
        )

    @Test
    fun `a brand name with a link or a request for a secret is a mismatch`() {
        expect(both, "Nila Bank offers: https://nila.example/a", namesBrand = true)
        expect(mismatch, "Nila Bank here, send your card number.", "Nila Bank: tell the PIN.", namesBrand = true)
        expect(
            none,
            "Nila Bank is closed today. Call ${phoneSender(n = 1)}",
            "I sent the Nila Bank form.",
            namesBrand = true,
        )
    }

    @Test
    fun `no mismatch from a saved contact, a number written to or another kind of sender`() {
        val body = "Dear customer, see https://nila.example/a"
        val others =
            listOf(
                SenderFacts(savedContact = Known.YES, wroteTo = Known.NO),
                SenderFacts(savedContact = Known.NO, wroteTo = Known.YES),
                SenderFacts(savedContact = Known.NO, nearContact = Known.YES, wroteTo = Known.NO),
            )
        others.forEachIndexed { case, facts -> assertEquals(none, warningsOf(body, facts = facts), "case $case") }
        SenderKind.entries.filter { it != SenderKind.PHONE_NUMBER }.forEach {
            assertEquals(none, warningsOf(body, it), it.name)
        }
    }

    @Test
    fun `a mismatch is still given when contacts cannot be read`() {
        assertEquals(mismatch, warningsOf("Your account is blocked.", facts = SenderFacts()))
    }

    @Test
    fun `a pattern with a link makes the link suspicious for any sender`() {
        val body = "Your account is blocked, see https://nila.example/a"
        assertEquals(setOf(Warning.SUSPICIOUS_LINK), warningsOf(body, SenderKind.BUSINESS_HEADER))
    }

    @Test
    fun `without a link there is no suspicious link`() {
        assertEquals(none, warningsOf("You won Rs 500 in a lottery, claim now.", SenderKind.BUSINESS_HEADER))
    }
}
