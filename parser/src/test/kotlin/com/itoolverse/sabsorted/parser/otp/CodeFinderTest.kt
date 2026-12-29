// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CodeFinderTest {
    @Test
    fun `codes are ordered direct form first, then after is, then nearest`() =
        assertCodes(
            "OTP box 7712 opens. Pickup code 3812" to "3812 7712",
            "OTP box 7712 and the other is 9047" to "9047 7712",
            "Locker 5566 for the OTP holder, gate 7788" to "5566 7788",
            "Pickup code 1111, delivery code 2222, collection code 3333" to "1111 2222 3333",
        )

    @Test
    fun `several codes are labelled by the words before their code word`() {
        val result = found("Pickup code 3812 and delivery OTP 9047 for your parcel.")
        assertEquals(listOf("Pickup", "delivery"), result.codes.map { it.label })
        assertNull(found("Pickup code 3812 for your parcel.").codes.single().label)
    }

    @Test
    fun `the purpose comes from the words of the message`() {
        val cases =
            listOf(
                "739204 is the OTP to pay Rs 1,240.00 at Green Leaf Cafe." to "to pay Rs 1,240.00 at Green Leaf Cafe",
                "OTP to log in to your account: 482915" to "to log in to your account",
                "Your OTP for login is 482915." to "for login",
                "सत्यापन के लिए 482915 दर्ज करें" to "सत्यापन के लिए",
                "MunchMitra login ke liye aapka code 4471 hai" to "MunchMitra login ke liye",
                "482915 is your OTP for the parcel" to null,
                "Your OTP is 482915. Call us to pay." to null,
                "OTP 482915 to pay the very long named shop of green leaves and fine teas in the old town market" to
                    null,
            )
        val wrong = cases.indices.filter { found(cases[it].first).purpose != cases[it].second }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `a code in mixed digits is read as one number`() =
        assertCodes(
            "आपका ओटीपी ४८2९१5 है" to "482915",
            "Your OTP is ４８２９１５" to "482915",
            "Your OTP is 𝟒𝟖𝟐𝟗𝟏𝟓" to "482915",
        )

    @Test
    fun `codes are read up to the cut and not across or after it`() {
        val filler = "word "
        val before = filler.repeat(700) + "Your OTP is 482915. " + filler.repeat(200)
        val across = filler.repeat(798) + "OTP is 482915 " + filler.repeat(10)
        val after = filler.repeat(810) + "Your OTP is 482915."
        val tail = filler.repeat(780) + "Your OTP is 482915 and " + filler.repeat(50)
        val finishedLine = filler.repeat(780) + "Your OTP is 482915.\n" + filler.repeat(50)
        assertEquals(listOf("482915"), values(before))
        assertEquals(emptyList<String>(), values(across))
        assertEquals(emptyList<String>(), values(after))
        assertEquals(emptyList<String>(), values(tail))
        assertEquals(listOf("482915"), values(finishedLine))
        assertTrue(found(tail).isProtected)
    }

    @Test
    fun `hostile text finishes in time and offers nothing wrong`() {
        val bodies =
            listOf(
                "1".repeat(100_000),
                "OTP" + "1".repeat(100_000),
                "OTP 4821 ".repeat(20_000),
                "1234-".repeat(20_000),
                "do not share code : ".repeat(5_000),
                "a.example 4821 ".repeat(5_000),
                "OTP \uD800 \u0000 ४८",
                "",
            )
        val start = System.nanoTime()
        for (body in bodies) found(body)
        assertTrue(System.nanoTime() - start < 5_000_000_000L)
        assertEquals(emptyList<String>(), values(bodies[0]))
        assertEquals(emptyList<String>(), values(bodies[1]))
    }
}
