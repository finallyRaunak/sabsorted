// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Test

/** A code on a later line, after a label that speaks of proving who you are. */
class CodeProofLabelTest {
    @Test
    fun `such a label states the code when a strong word stands elsewhere`() =
        assertCodes(
            "OTP generated.\nVerification: 482915" to "482915",
            "Please use the OTP sent.\nYour login: 482915" to "482915",
            "OTP sent.\nVerify: 482915" to "482915",
            "OTP sent.\nLog in: 482915" to "482915",
            "OTP sent.\nSign in: 482915" to "482915",
            "OTP sent.\nSign-in: 482915" to "482915",
            "OTP sent.\nAuthentication: 482915" to "482915",
            "OTP sent.\nAccess: 482915" to "482915",
            "OTP sent.\nActivation: 482915" to "482915",
            "OTP sent.\nRegistration: 482915" to "482915",
            "OTP sent.\nPassword is: 482915" to "482915",
            "ओटीपी भेजा गया है।\nसत्यापन: 482915" to "482915",
            "ओटीपी भेजा गया है।\nलॉगिन: 482915" to "482915",
            "OTP bheja gaya hai.\nAapka login: 482915" to "482915",
        )

    @Test
    fun `other labels and messages without such a word give none`() =
        assertCodes(
            "OTP sent.\nLogin help: 155260" to "",
            "OTP sent.\nVerification desk: 612233" to "",
            "OTP sent.\nLogin terminal: 612233" to "",
            "OTP sent for verification.\nReport: 155260" to "",
            "OTP login.\nOrder value: 1299" to "",
            "OTP login.\nRoute: 88120" to "",
            "OTP verification.\nRef: 612233" to "",
            "OTP login.\nCustomer: 612233" to "",
            "OTP login.\nHelpline: 155260" to "",
            "OTP sent.\nRegistration no: 612233" to "",
            "OTP sent.\nAccess number: 612233" to "",
            "Your account is ready.\nLogin: 482915" to "",
        )

    @Test
    fun `beside nothing but warnings such a label still states the code`() =
        assertCodes(
            "Do not share this OTP with anyone.\nVerification: 482915" to "482915",
            "Never share your OTP. Your login: 482915" to "482915",
            "Do not share your OTP.\nLogin: 482915" to "482915",
            "Verification: 482915\nDo not share your OTP" to "482915",
            "किसी को OTP न बताएं।\nसत्यापन: 482915" to "482915",
            "Kisi ko OTP na batayein.\nAapka login: 482915" to "482915",
        )

    @Test
    fun `beside nothing but warnings other labels give none`() =
        assertCodes(
            "Do not share your OTP.\nLogin help: 155260" to "",
            "Do not share your OTP.\nVerification desk: 612233" to "",
            "Never share your OTP.\nRegistration no: 612233" to "",
            "Never share your OTP.\nReport: 155260" to "",
            "Kisi ko OTP na batayein.\nCustomer: 612233" to "",
            "Do not share your OTP.\nLogin: 482915 or 612233" to "",
            "Rs 450 debited from a/c XX4821. Kisi ko OTP na batayein. Terminal: 612233" to "",
            "Rs 450 debited from a/c XX4821. Beware of OTP fraud. Report: 155260" to "",
            "Out for delivery! Please keep the OTP handy. Order value: 1299" to "",
            "Your order is out for delivery. OTP will be sent shortly. Route: 88120" to "",
        )
}
