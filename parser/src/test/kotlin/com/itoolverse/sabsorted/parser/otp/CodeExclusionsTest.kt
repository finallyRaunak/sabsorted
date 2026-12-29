// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Test

/** Each case has a strong word or a direct form, so only the exclusion can rule the number out. */
class CodeExclusionsTest {
    @Test
    fun `a number of an amount is not a code`() =
        assertCodes(
            "OTP needed to pay Rs 4821" to "",
            "OTP needed to pay 4821/-" to "",
            "OTP needed to pay 4,821" to "",
            "OTP needed to pay 4821.50" to "",
            "OTP needed: account debited by 4821" to "",
            "OTP needed: amount credited with 4821" to "",
            "OTP needed to pay 4821 rupees" to "",
        )

    @Test
    fun `dates, years, times and percentages are not codes`() =
        assertCodes(
            "OTP sent on 27-12-2026" to "",
            "OTP sent on 27 Dec 2026" to "",
            "OTP for Dec 2026 statement" to "",
            "OTP for the year 2026" to "",
            "OTP scheme 4821%" to "",
        )

    @Test
    fun `a number before a time unit is not a code`() =
        assertCodes(
            *"seconds sec minutes mins min hours hrs days सेकंड मिनट घंटे दिन"
                .split(' ')
                .map { "OTP lasts 1800 $it" to "" }
                .toTypedArray(),
        )

    @Test
    fun `a number after a word for calling or sending is not a code`() =
        assertCodes(
            "No OTP? SMS BLOCK 4821" to "",
            "No OTP? Call 14448" to "",
            "No OTP? Dial 14448" to "",
            "No OTP? SMS 56767" to "",
            "No OTP? Send HELP to 56767" to "",
            "Your OTP is 482915. Not you? Helpline 14448." to "482915",
            "Your OTP is 482915. Toll free: 14448." to "482915",
        )

    @Test
    fun `masked and last digits are not codes`() =
        assertCodes(
            "OTP for card XX1234" to "",
            "OTP for card **1234" to "",
            "OTP for card XX 1234" to "",
            "OTP for card ** 1234" to "",
            "OTP for card ending 1234" to "",
            "OTP for card ending with 1234" to "",
            "OTP for card X4821 is 739204" to "739204",
        )

    @Test
    fun `account and card numbers are not codes`() =
        assertCodes(
            "OTP for account 4821" to "",
            "OTP for a/c no. 4821" to "",
            "OTP for acct number 4821" to "",
            "OTP for card id 4821" to "",
            "OTP के लिए खाता 4821" to "",
            "Your code for account: 4821, use it" to "",
            "Your code for account is 4821, use it" to "",
        )

    @Test
    fun `numbered references are not codes`() =
        assertCodes(
            "OTP for order id 4821" to "",
            "OTP for ref no 4821" to "",
            "OTP for txn number: 4821" to "",
            "OTP for booking #4821" to "",
            "OTP for application no. is 4821" to "",
            "OTP for ticket number 4821" to "",
            "OTP for invoice no 4821" to "",
            "OTP के लिए ऑर्डर नंबर 4821" to "",
        )

    @Test
    fun `a number after a bare reference word gives way to another`() =
        assertCodes(
            "OTP for order 58213 is 482915" to "482915",
            "For order 58213 the OTP is 482915" to "482915",
            "Please note booking 58213. OTP sent separately" to "",
            "OTP sent for booking 58213" to "",
        )

    @Test
    fun `tracking numbers are not codes`() =
        assertCodes(
            "OTP for PNR 48215566" to "",
            "OTP for AWB: 48215566" to "",
            "OTP for tracking id is 48215566" to "",
            "OTP for tracking no. 48215566" to "",
            "OTP for PNR-482155" to "",
        )

    @Test
    fun `postal and other named codes are not codes`() =
        assertCodes(
            "OTP delivery at PIN code 560001" to "",
            "OTP delivery at pincode: 560001" to "",
            "Share OTP at branch code 4821" to "",
            "IFSC code 4821, share it" to "",
            "error code 4821, login again" to "",
            "area code 4821 is your code, use it" to "",
            "Use promo code 4821 to verify" to "",
            "Use coupon code 4821 to login" to "",
            "OTP offer code 4821" to "",
        )

    @Test
    fun `numbers inside addresses and call-back numbers are not codes`() =
        assertCodes(
            "OTP help at https://kartly.example/4821" to "",
            "OTP help at www.kartly.example/a?id=4821" to "",
            "OTP help at kartly-4821.example" to "",
            "OTP help on 1800 200 4821" to "",
            "OTP help on +91 55500 00001" to "",
            "Your OTP is 482915.do not share it" to "482915",
            "Your OTP is A7B92K.do not share" to "A7B92K",
        )

    @Test
    fun `offer wording without a strong word or a direct form gives no code`() =
        assertCodes(
            "Flat 20% off today, use code 4821 at checkout" to "",
            "Get cashback, enter code 48215 to pay" to "",
            "Use code 4821 to claim your 20% discount" to "",
            "Your OTP is 4821 for the 20% discount" to "4821",
        )

    @Test
    fun `grouped numbers are not two equal halves`() =
        assertCodes(
            "OTP for card 4111 1111 1111 1111" to "",
            "OTP id 482-915-482" to "",
            "OTP 4829-1573" to "48291573",
            "OTP for FY 2026-27 filing is 482915" to "482915",
        )
}
