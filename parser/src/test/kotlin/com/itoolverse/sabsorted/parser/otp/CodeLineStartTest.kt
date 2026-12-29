// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Test

/** Made-up messages where a code opens a line, has its own strong word, or sits near a label. */
class CodeLineStartTest {
    @Test
    fun `a number that begins a sentence before advice or validity`() =
        assertCodes(
            "482915 - do not share this OTP with anyone, even bank staff" to "482915",
            "482915 Never share this OTP." to "482915",
            "Your OTP for Demo\n482915 Valid for 10 mins" to "482915",
            "482915 Don't share this OTP." to "482915",
            "482915 – never share this OTP." to "482915",
            "482915 kisi ko na batayein. Yeh OTP hai." to "482915",
            "482915 - इसे किसी को न बताएं। यह ओटीपी है" to "482915",
        )

    @Test
    fun `a gas delivery code has its own word`() =
        assertCodes(
            "Your DAC is 5012" to "5012",
            "DAC 5012 for your gas refill" to "5012",
            "delivery authentication code: 5012" to "5012",
        )

    @Test
    fun `a postal pin is no code without a use word`() =
        assertCodes(
            "Demo Store, MG Road, Pune. PIN: 411001" to "",
            "Delivery address updated: PIN 560001" to "",
            "Demo Store, Pune. Pin - 411001" to "",
            "PIN: 4821" to "4821",
            "PIN: 482915. Do not share. Use it to log in." to "482915",
            "Your one time pin 482915" to "482915",
        )

    @Test
    fun `a blocked word also counts across a colon`() =
        assertCodes(
            "Error: code 5003" to "",
            "Status: code 4001" to "",
            "Promo: code 5000 on your next order" to "",
            "Coupon: code 5000" to "",
            "Offer: code 5000" to "",
            "Demo Bank: code 482915 to log in" to "482915",
        )

    @Test
    fun `a number after a linking word wins over one after a colon`() =
        assertCodes(
            "OTP for user ID: 88213 is 482915" to "482915",
            "OTP on device: 5521 is 482915" to "482915",
        )

    @Test
    fun `a blocked word in an earlier sentence does not count`() =
        assertCodes(
            "Track your delivery status. Code 4821 for the agent." to "4821",
            "Check your application status.\nCode: 482915 to log in" to "482915",
            "See our offer. Code 482915 to log in" to "482915",
            "Error: code 5003" to "",
        )
}
