// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Numbers that only sit near a code word, and the warnings that say nothing about them. */
class CodeLookAlikeTest {
    private val debit = "Rs 450 debited from a/c XX4821."

    @Test
    fun `a warning with the code word in the middle offers and protects nothing`() {
        val bodies =
            listOf(
                "$debit Kisi ko OTP na batayein. Terminal: 612233",
                "$debit किसी को OTP न बताएं। टर्मिनल: 612233",
                "$debit Kisi ko bhi apna OTP mat batana. Terminal 612233",
                "$debit Do not reveal your OTP to anyone. Ref: 612233",
                "$debit Beware of OTP fraud. Report: 155260",
                "$debit Bank never asks OTP. Report: 155260",
                "$debit Bank never asks for OTP. Report: 155260",
                "$debit Nothing is done without OTP. Report: 155260",
            )
        val wrong =
            bodies.indices.filter {
                val result = found(bodies[it])
                result.codes.isNotEmpty() || result.isProtected
            }
        assertEquals(emptyList<Int>(), wrong, "wrong cases")
    }

    @Test
    fun `in another sentence a label other than a code word names its own number`() =
        assertCodes(
            "Out for delivery! Please keep the OTP handy. Order value: 1299" to "",
            "Your order is out for delivery. OTP will be sent shortly. Route: 88120" to "",
            "Try our new OTP-based login. Join 25000 merchants today" to "",
            "OTP-based login is now live for 25000 merchants." to "",
            "OTP based login is here, join 25000 merchants" to "",
        )

    @Test
    fun `a code stays a code beside the same wordings`() =
        assertCodes(
            "OTP for your login.\nOTP: 482915" to "482915",
            "Keep the OTP ready. Login code: 482915" to "482915",
            "Keep the OTP ready.\n: 482915" to "482915",
            "Use the OTP below to log in:\n482915" to "482915",
            "482915. Kisi ko OTP na batayein" to "482915",
            "482915\nकिसी को OTP न बताएं" to "482915",
            "482915\nDo not reveal OTP to anyone" to "482915",
            "Login ke liye 482915 daalein. Kisi ko OTP na batayein" to "482915",
            "Do not reveal OTP 482915 to anyone" to "482915",
            "Your OTP is 482915. Beware of OTP fraud" to "482915",
            "Do not hand over the parcel without OTP 4821" to "4821",
            "Your OTP based login code is 482915" to "482915",
        )
}
