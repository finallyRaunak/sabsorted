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
            "Do not share your OTP.\nLogin: 482915" to "",
        )
}
