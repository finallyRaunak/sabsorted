// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class CodeWarningsTest {
    private val warnings =
        listOf(
            "Never share your OTP",
            "Do not share the OTP",
            "Don't share OTP",
            "We never asks for your OTP",
            "We never ask for OTP",
            "Do not disclose your OTP",
            "Don't disclose OTP",
            "Never disclose the OTP",
            "Do not tell your OTP",
            "Kartly will not ask for your OTP",
            "We do not ask for a password or OTP",
            "अपना ओटीपी साझा न करें",
            "अपना ओटीपी साझा ना करें",
            "ओटीपी किसी को न बताएं",
            "ओटीपी किसी को मत बताइए",
            "OTP kisi ko na batayein",
            "OTP kisi ko mat batana",
            "OTP share na karein",
            "OTP share mat karo",
        )

    @Test
    fun `a warning alone protects nothing and makes no code`() {
        val wrong =
            warnings.indices.filter { at ->
                val result = found("${warnings[at]}. Branch 48215 is open")
                result.isProtected || result.codes.isNotEmpty()
            }
        assertEquals(emptyList<Int>(), wrong, "wrong warnings")
    }

    @Test
    fun `a warning about a list covers each code word in it`() {
        val bodies =
            listOf(
                "Do not share OTP, CVV or PIN with anyone. Demo Bank 2026",
                "Never share your OTP or UPI PIN. Sent from 56161 to protect you.",
                "Do not share OTP or ATM PIN with anyone. -Demo Bank 56161",
                "Never share your OTP or net banking password. Branch 48215",
                "Demo Bank never calls for OTP. Branch timings 1000 to 1600",
                "We never call for OTP. Branch 48215 is open",
                "Demo Bank never calls asking for OTP. Branch 48215",
                "We never ask for your OTP. Branch 48215",
                "Demo never asks for OTP. Branch 48215",
                "Demo will never ask for your OTP. Branch 48215",
                "Never share your PIN, password or OTP. Branch 48215",
                "अपना ओटीपी, पिन या पासवर्ड किसी को न बताएं। शाखा 48215",
            )
        val wrong = bodies.indices.filter { values(bodies[it]).isNotEmpty() || found(bodies[it]).isProtected }
        assertEquals(emptyList<Int>(), wrong, "wrong cases")
    }

    @Test
    fun `a warning that is not about a list leaves the other code word alone`() =
        assertCodes(
            "Enter OTP, never share PIN. 482915" to "482915",
        )

    @Test
    fun `the only number is the code when the warning speaks of this code`() =
        assertCodes(
            "Do not share this OTP. 482915" to "482915",
            "482915\nDo not share this OTP with anyone" to "482915",
            "Ye OTP kisi ko na batayein. 482915" to "482915",
            "यह ओटीपी किसी को न बताएं। 482915" to "482915",
            "is OTP ko kisi ko mat batana. 482915" to "482915",
            "Never share your OTP. Helpline 14448" to "",
            "Never share your OTP. 482915" to "",
            "Do not share this OTP. 482915 or 557201" to "",
            "Do not share this OTP with anyone. A/c bal 12000" to "",
            "Do not share this OTP. Balance 12000" to "",
            "Do not share this OTP. Your account was opened 482915" to "",
            "Do not share this OTP. Flat 4821" to "",
        )

    @Test
    fun `a number directly after the warned word is a code`() =
        assertCodes(
            "Do not share OTP 482915" to "482915",
            "Do not share OTP is 482915" to "482915",
            "Never share OTP: 482915" to "482915",
            "Do not share this code with anyone: 482915" to "482915",
            "Do not share OTP with agent 48215" to "",
            "ओटीपी 482915 किसी को न बताएं" to "482915",
            "OTP 482915 kisi ko mat batana" to "482915",
        )

    @Test
    fun `a code word that states the code is not only a warning`() =
        assertCodes(
            "482915 Kartly ka OTP hai, kisi ko na batayein" to "482915",
            "482915 आपका ओटीपी है, किसी को न बताएं" to "482915",
        )

    @Test
    fun `a warning beside a code does not hide it`() =
        assertCodes(
            "482915 is your OTP. Do not share it" to "482915",
            "Your OTP is 482915, do not share this OTP" to "482915",
        )

    @Test
    fun `a message with a strong word and no readable code is protected`() {
        assertEquals(true, found("OTP for order 4821").isProtected)
        assertFalse(found("Never share your OTP").isProtected)
        assertFalse(found("Order 4821 is packed").isProtected)
    }
}
