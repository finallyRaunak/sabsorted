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
    fun `a DAC shaped as a year, or beside a flat or a room, is still a code`() {
        check(listOf("2045"), "Your DAC is 2045. Share it with the delivery person.")
        check(listOf("1987"), "DAC 1987 for your Demo Gas refill")
        check(listOf("2031"), "आपके सिलेंडर का DAC 2031 है")
        check(listOf("1990"), "Your DAC for refill is 1990")
        check(listOf("5526"), "DAC 5526 flat no 12", "DAC 5526 room delivery ke liye")
    }

    @Test
    fun `a number beside a meeting, a hall or a report is no DAC`() {
        check(
            emptyList(),
            "DAC meeting at 4482 hall",
            "DAC report 4482",
            "DAC meeting 2026",
            "Flat 1203 - DAC 2026 report",
        )
    }

    @Test
    fun `a noun straight after a stated code takes nothing away`() {
        check(
            listOf("773190"),
            "Your OTP is 773190 Members must not share it",
            "Your OTP is 773190 Customers are advised not to share",
            "OTP 773190 users are advised not to share",
            "आपका ओटीपी 773190 सदस्य इसे साझा न करें",
            "OTP-based login: 773190 users must not share it",
            "OTP 773190 log karke aage badhein",
            "OTP based login 773190 users must not share it",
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
        )
    }

    @Test
    fun `members who joined are counted, unless the number is stated or follows the code word`() {
        check(
            emptyList(),
            "आपका पासवर्ड वैध है, 2500 सदस्य जुड़े",
            "आपका पासवर्ड वैध है, 2500 सदस्य जुड़ चुके हैं",
            "Your password is valid, over 2500 members joined",
            "Login to see why 2500 users accept the new password",
        )
        check(listOf("773190"), "OTP 773190 members joined", "Your OTP is 773190 members joined")
        check(listOf("482915"), "OTP debited warning aside, 482915 रुपया is your code. OTP 482915 रुपया")
    }

    @Test
    fun `a PIN for a locker, a gate or a parcel is a code`() {
        check(
            listOf("640912"),
            "Demo Nagar locker PIN 640912, valid today",
            "Demo Road gate PIN 640912, valid today",
            "Sector 5 parcel PIN 640912, valid today",
            "Demo Chowk pickup PIN 640912, valid today",
        )
    }

    @Test
    fun `a rupee spelling beside a code takes nothing away`() {
        check(
            listOf("482915"),
            "Use code 482915 rupaya bhejne ke liye",
            "OTP 482915 rupee transfer. Do not share",
            "Your OTP is 482915 रुपया भेजने के लिए",
            "482915 रू भेजने का ओटीपी है",
            "OTP hai 482915 rupiya bhejne ke liye",
            "रुपया 482915 ओटीपी",
            "Use code 482915 rupay se payment karne ke liye",
        )
    }

    @Test
    fun `words after a DAC that are no meeting take nothing away`() {
        check(listOf("4821"), "DAC 4821, report to the agency if late", "DAC 4821 report any delay to us")
    }

    @Test
    fun `a PIN that is the one code of a message is a code`() {
        check(listOf("482915"), "Near Demo Chowk counter, ATM PIN 482915. Use it today")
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
