// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CodeFinderTest {
    @Test
    fun `codes are ordered direct form first, then after is, then nearest`() =
        assertCodes(
            "OTP box 7712 opens. Pickup code 3812" to "3812",
            "OTP box 7712 and the other is 9047" to "9047",
            "Locker 5566 for the OTP holder, desk 7788" to "5566",
            "Pickup code 1111, delivery code 2222, collection code 3333" to "1111 2222 3333",
        )

    @Test
    fun `several codes are labelled by the words before their code word`() {
        val result = found("Pickup code 3812 and delivery OTP 9047 for your parcel.")
        assertTrue(result.codes.map { it.label } == listOf("Pickup", "delivery"), "labels")
        assertTrue(found("Pickup code 3812 for your parcel.").codes.single().label == null, "no label")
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
        val expected = listOf(1, 0, 0, 0, 1)
        val offered = listOf(before, across, after, tail, finishedLine).map { values(it).size }
        assertEquals(expected, offered)
        assertTrue(found(tail).isProtected)
    }

    @Test
    fun `numbers from the cut on do not take the place of an earlier one`() {
        val body = "OTP box 7712 opens. " + "word ".repeat(775) + "Your OTP is 482915 and " + "word ".repeat(50)
        assertTrue(values(body) == listOf("7712"), "the earlier number")
    }

    @Test
    fun `hostile text finishes in time and offers nothing wrong`() {
        // Each body with the number of codes it has.
        val bodies =
            listOf(
                "1".repeat(100_000) to 0,
                "OTP" + "1".repeat(100_000) to 0,
                "OTP 4821 ".repeat(20_000) to 1,
                "1234-".repeat(20_000) to 0,
                "do not share code : ".repeat(5_000) to 0,
                "a.example 4821 ".repeat(5_000) to 0,
                "OTP \uD800 \u0000 ४८" to 0,
                "" to 0,
            )
        val start = System.nanoTime()
        val wrong = bodies.indices.filter { values(bodies[it].first).size != bodies[it].second }
        assertTrue(System.nanoTime() - start < 5_000_000_000L)
        assertEquals(emptyList<Int>(), wrong, "wrong cases")
    }

    // Numbers of six digits are also asked whether they are postal codes, which must not take a pass
    // over the whole message for each of them.
    @Test
    fun `many six digit numbers take no longer than as many of seven`() {
        fun fastest(body: String): Long {
            repeat(TIMED_RUNS) { found(body) }
            return (1..TIMED_RUNS).minOf {
                val start = System.nanoTime()
                found(body)
                System.nanoTime() - start
            }
        }
        val six = fastest("482915 ".repeat(500))
        val seven = fastest("4829155 ".repeat(500))
        assertTrue(six <= seven * 2 + 2_000_000L, "six ${six / 1000} us, seven ${seven / 1000} us")
    }
}

private const val TIMED_RUNS = 15
