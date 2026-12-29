// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.sorting.LISTED
import com.itoolverse.sabsorted.parser.sorting.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Messages that carry a code must keep it whatever brand or service word stands beside it. */
class CodeKeptTest {
    private fun check(
        expected: List<String>,
        vararg bodies: String,
    ) = bodies.forEachIndexed { at, body ->
        assertEquals(expected, sorted(LISTED, body).codes.codes.map { it.value }, "case $at")
    }

    @Test
    fun `the name of the RuPay card takes no code away`() {
        check(
            listOf("482915"),
            "OTP for RuPay: 482915",
            "482915 RuPay PaySecure OTP. Do not share.",
            "Your OTP to activate RuPay 482915",
            "Enter 482915 RuPay secure code to proceed",
            "Use OTP on RuPay 482915 to verify",
            "482915 RuPay OTP hai",
        )
        check(listOf("3812"), "Aapka delivery code 3812 rupay nahi dene hain")
        assertNull(sorted(LISTED, "482915 RuPay PaySecure OTP. Do not share.").money.amountPaise)
    }

    @Test
    fun `DAC is a plain code word`() {
        check(
            listOf("4821"),
            "आपका DAC 4821 है",
            "Aapka DAC 4821 hai.",
            "DAC 4821 hai aapka",
            "Your DAC for Cash Memo 884120 is 4821",
            "DAC for your Demo Gas booking is 4821.",
            "Booking 884120: DAC - 4821",
            "DAC for booking 12345 is 4821",
            "HP: Your DAC 4821 for cash memo 884120",
            "DAC no 4821 for your refill",
        )
    }

    @Test
    fun `a number beside a place or an event, or a year, is no DAC`() {
        check(
            emptyList(),
            "DAC meeting at 4482 hall",
            "DAC in room 4482",
            "DAC report 4482",
            "DAC flat 4482",
            "DAC meeting 2026",
        )
    }

    @Test
    fun `an OTP based login still states its code`() {
        check(
            listOf("482915"),
            "OTP based login: 482915. Valid for 10 mins.",
            "Use OTP based authentication 482915",
            "For OTP based login use 482915",
            "OTP-based txn: 482915 for Rs 500",
            "482915 is the OTP based verification number for your login",
            "Your OTP-based transaction password is 482915",
            "Login using OTP based verification. 482915",
            "Your OTP based login is 482915",
            "OTP 482915 log in to continue",
        )
    }

    @Test
    fun `a number that counts something is no code`() {
        check(
            emptyList(),
            "OTP-based login is now live for 25000 merchants.",
            "ओटीपी से लॉगिन अब 5000 शाखाओं में",
            "Survey code of conduct: 4500 members joined. Login to read.",
            "Login code of 4500 customers leaked. Read more.",
            "ओटीपी सेवा से 5000 सदस्य जुड़े",
            "आपका पासवर्ड वैध है, 2500 सदस्य जुड़े",
        )
    }

    @Test
    fun `a one time PIN is a code in Hindi too`() {
        check(listOf("418830"), "वन टाइम पिन 418830 है")
    }

    @Test
    fun `a PIN to open a locker is no postal code`() {
        check(listOf("482915"), "use PIN 482915 to open locker", "Near gate use PIN 482915 to open locker")
    }
}
