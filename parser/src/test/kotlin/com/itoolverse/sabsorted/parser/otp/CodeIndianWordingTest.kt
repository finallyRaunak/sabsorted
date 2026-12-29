// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.sorting.LISTED
import com.itoolverse.sabsorted.parser.sorting.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CodeIndianWordingTest {
    private fun codes(body: String) = sorted(LISTED, body).codes.codes.map { it.value }

    private fun check(
        case: String,
        expected: List<String>,
        body: String,
    ) = assertEquals(expected, codes(body), case)

    @Test
    fun `Hindi spellings of the strong code words count`() {
        check("verification code", listOf("4821"), "आपका वेरिफिकेशन कोड 4821")
        check("security code", listOf("4821"), "सिक्योरिटी कोड: 4821")
        check("login code", listOf("4821"), "लॉगिन कोड 4821")
        check("one time pin", listOf("4821"), "वन टाइम पिन 4821")
    }

    @Test
    fun `Hindi and Hinglish words for use make a weak code word count`() {
        check("vaidh", listOf("482915"), "482915 कोड 10 मिनट तक वैध है")
        check("upyog", listOf("482915"), "कोड 482915 का उपयोग करें")
        check("istemal", listOf("482915"), "Is code ka istemal karein: 482915")
        check("darj", listOf("482915"), "App mein code darj karein 482915")
    }

    @Test
    fun `enter a number to log in is a direct form in Hindi and Hinglish`() {
        check("login ke liye", listOf("7294"), "ऐप में लॉगिन के लिए 7294 दर्ज करें")
        check("login hetu", listOf("7294"), "लॉगिन हेतु 7294 डालें")
        check("satyapan hetu", listOf("7294"), "सत्यापन हेतु 7294 दर्ज करें")
        check("hinglish enter", listOf("7294"), "Login ke liye 7294 enter karein")
    }

    @Test
    fun `DAC is a code word only beside a delivery or a word that hands the number over`() {
        check("meeting", emptyList(), "DAC meeting at 4482 hall")
        check("report", emptyList(), "Flat 1203 - DAC 2026 report")
        check("cylinder", listOf("4482"), "DAC for your cylinder refill 4482")
        check("stated", listOf("4482"), "Your DAC is 4482")
        check("share", listOf("4482"), "Share DAC 4482 with the agent")
        check("Hindi gas", listOf("4482"), "गैस सिलेंडर के लिए DAC 4482")
    }

    @Test
    fun `an OTP-based service offers no number but stays protected`() {
        val result = sorted(LISTED, "OTP-based login is now live at 25000 merchants")

        assertEquals(emptyList<String>(), result.codes.codes.map { it.value })
        assertTrue(result.codes.isProtected)
        check("real code", listOf("4821"), "OTP based login: your OTP is 4821")
    }

    @Test
    fun `a postal PIN after an address is no code though the message says use`() {
        check("road", emptyList(), "Use the OTP at our desk, MG Road, Pune PIN 411001")
        check("nagar", emptyList(), "Enter OTP at counter. Shastri Nagar PIN: 411001")
        check("own pin", listOf("482915"), "Use PIN: 482915 to log in")
    }

    @Test
    fun `one code word may speak of two codes`() {
        check("English", listOf("3812", "9047"), "OTP for pickup is 3812 and for drop is 9047")
        check("Hinglish", listOf("3812", "9047"), "OTP pickup ke liye 3812 hai aur drop ke liye 9047")
        check("no second use", listOf("3812"), "OTP for pickup is 3812 and for help call 9047")
        check("amount", listOf("3812"), "OTP for pickup is 3812 and for the ride is Rs 9047")
    }

    @Test
    fun `the purpose keeps the nukta as written`() {
        val body = "482915 आपका ओटीपी है ख़रीद के भुगतान के लिए"

        assertTrue(
            sorted(LISTED, body)
                .codes.purpose
                .orEmpty()
                .contains("ख़रीद"),
            "nukta",
        )
    }

    @Test
    fun `a warned code word beside the code is quoted before a verb`() {
        val result = sorted(LISTED, "Do not share OTP 482915 to complete your payment")

        assertEquals("OTP", result.evidence.words)
    }
}
