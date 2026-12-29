// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Test

/** A code on a later line, after words that say what to do with it. */
class CodeTellingLabelTest {
    @Test
    fun `words that say to hand over or type the number state it`() =
        assertCodes(
            "OTP for delivery. Share with agent: 4417" to "4417",
            "OTP for delivery.\nShare this code with the agent: 4417" to "4417",
            "OTP generated successfully. Use this number: 338812" to "338812",
            "OTP generated. Use this code: 338812" to "338812",
            "OTP for payment of Rs 500. Enter this: 338812" to "338812",
            "ओटीपी भेजा गया है। दर्ज करें: 338812" to "338812",
            "ओटीपी भेजा गया है। एजेंट के साथ साझा करें: 4417" to "4417",
            "OTP bheja gaya hai. Yeh daalein: 338812" to "338812",
            "OTP sent. Agent ke saath share karein: 4417" to "4417",
            "Do not share your OTP. Enter this: 338812" to "338812",
        )

    @Test
    fun `other words before a colon give none`() =
        assertCodes(
            "OTP sent. To report misuse call: 155260" to "",
            "OTP sent. Share feedback: 48291" to "",
            "OTP sent. Use coupon: 4826" to "",
            "OTP sent. Enter coupon: 4826" to "",
            "Do not share. Terminal: 612233" to "",
            "OTP sent. Card used at terminal: 612233" to "",
            "OTP sent. Do not enter this: 338812" to "",
            "OTP sent. Never share with anyone: 338812" to "",
            "OTP sent. Share with us, ref: 612233" to "",
            "OTP sent. Enter at terminal: 612233" to "",
            "OTP sent. To enter the draw call: 155260" to "",
            "OTP sent. अपनी राय साझा करें: 48291" to "",
            "Your parcel is packed. Share with agent: 4417" to "",
        )
}
