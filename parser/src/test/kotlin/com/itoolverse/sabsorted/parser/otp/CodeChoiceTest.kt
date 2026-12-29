// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Which numbers of a message are offered when more than one has the shape of a code. */
class CodeChoiceTest {
    private fun assertNoneButProtected(vararg bodies: String) {
        val wrong = bodies.indices.filter { values(bodies[it]).isNotEmpty() || !found(bodies[it]).isProtected }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `only the numbers with the strongest link are offered`() =
        assertCodes(
            "Your parcel 55821 OTP 4417" to "4417",
            "Consignment no 55821, OTP 4417" to "4417",
            "For complaint 448812 OTP 4417" to "4417",
            "Flat 1203 OTP 4417" to "4417",
            "Merchant 4521 OTP 482915" to "482915",
            "Dear customer 77881234, OTP 482915" to "482915",
            "Enter OTP 4417 to receive your parcel 55821" to "4417",
            "Share code with technician. Service request 4482193 closure code is 1188" to "1188",
            "Your OTP is 482915, Demo Bank 2026" to "482915",
            "Login OTP 482915, payment OTP 557201" to "482915 557201",
            "4417 is the one time password. Reference desk 5566" to "4417",
            "OTP box 7712 opens. Pickup code 3812" to "3812",
        )

    @Test
    fun `numbers listed beside an offered one are offered too`() =
        assertCodes(
            "Your codes: 4417, 5521" to "4417 5521",
            "OTP 4417 or 5521" to "4417 5521",
            "OTP 4417 / 5521" to "4417 5521",
            "आपका ओटीपी 4417 या 5521" to "4417 5521",
            "OTP 4417 aur 5521" to "4417 5521",
            "OTP 4417, 2026" to "4417",
            "OTP 4417 55210" to "4417",
        )

    @Test
    fun `a labelled number or a year is offered only when it is stated as the code`() {
        assertNoneButProtected(
            "Forgot OTP? Visit the help desk, Flat 402, Tower 1100",
            "OTP based delivery. Over 5000 stores",
            "OTP is mandatory for withdrawals above 10000",
            "OTP verification done. Your request 4482 is complete",
            "OTP for order 4821. Demo Bank 2026",
            "OTP needed for more than 25000",
            "OTP needed at counter no. 4821",
        )
        assertCodes(
            "Your OTP is 2026" to "2026",
            "4821 OTP for the gate" to "4821",
        )
    }

    @Test
    fun `a year is never the second half of a code`() =
        assertCodes(
            "Your OTP is 5521 2026 Demo Bank" to "5521",
            "Your OTP is 482 915" to "482915",
            "Your OTP is 4829 1573" to "48291573",
        )

    @Test
    fun `a number after txn or order gives way only to one that may be offered`() {
        assertCodes(
            "OTP for your txn: 482915. Bank 2026" to "482915",
            "OTP for txn 482915. Customer care 14448" to "482915",
            "OTP for your txn 482915 at Store 4521" to "482915",
            "OTP for order 58213 is 482915" to "482915",
        )
        assertNoneButProtected("OTP for order 4821")
    }
}
