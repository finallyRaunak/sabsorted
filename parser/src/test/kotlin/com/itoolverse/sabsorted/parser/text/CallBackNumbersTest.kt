// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CallBackNumbersTest {
    private fun numbers(body: String): List<String> {
        val text = MessageText.of(body)
        return callBackNumbersIn(text).map { range -> range.joinToString(" ") { text.words[it].text } }
    }

    private fun none(vararg bodies: String) {
        for (body in bodies) assertEquals(emptyList<String>(), numbers(body), body)
    }

    @Test
    fun `ten or more digits are a call back number`() {
        val number = phoneSender(1)
        val digits = number.drop(3)
        assertEquals(listOf(number.drop(1)), numbers("call $number now"))
        assertEquals(listOf(digits), numbers("call $digits."))
        assertEquals(
            listOf("${digits.take(5)} ${digits.drop(5)}"),
            numbers("call ${digits.take(5)} ${digits.drop(5)} now"),
        )
        assertEquals(listOf("91 55500 00001"), numbers("+91 55500-00001"))
        assertEquals(listOf("555 000 0001"), numbers("ring 555-000-0001"))
    }

    @Test
    fun `a toll free number is read whole`() {
        assertEquals(listOf("1800 555 0199"), numbers("Call 1800 555 0199."))
        assertEquals(listOf("1860 555 0199"), numbers("Call 1860-555-0199"))
        assertEquals(listOf("18005550199"), numbers("Call 18005550199"))
        assertEquals(listOf("18005550"), numbers("Call 18005550"))
    }

    @Test
    fun `numbers beside a call back number are not taken into it`() {
        assertEquals(listOf("1800 555 0199"), numbers("OTP 482915 1800 555 0199"))
        assertEquals(listOf("5550000001"), numbers("OTP 482915 5550000001"))
        assertEquals(listOf("91 55500 00001"), numbers("code 482915 +91 55500 00001"))
    }

    @Test
    fun `short runs, broken runs, dates and amounts are not call back numbers`() {
        none(
            "ref 555000000",
            "55500 0000",
            "OTP is 180045",
            "year 1860",
            "55500\n00001",
            "55500, 00001",
            "55500 and 00001",
            "on 27-12-2026 10:30",
            "on 2026-12-27 1045",
            "on 27/12/26 123456",
            "Rs 5550000001",
            "debited by 5550000001",
            "XX5550000001",
        )
    }

    @Test
    fun `two short codes, or a code and a year or helpline, are not one number`() {
        none("Codes 4829 157390", "482915 4829", "OTP 482915 2026", "482915 1930", "Code 482915 - 2026")
    }

    @Test
    fun `a long group joins across a space only in a number that reads as a phone number`() {
        assertEquals(listOf("91 555000 0001"), numbers("+91 555000 0001"))
        assertEquals(listOf("022 55500001"), numbers("on 022 55500001"))
        assertEquals(listOf("91 55500001"), numbers("91 55500001"))
        assertEquals(listOf("1800 5550199"), numbers("1800 5550199"))
        assertEquals(listOf("55500 00001"), numbers("55500 00001"))
        assertEquals(listOf("555 000 0001"), numbers("555 000 0001"))
        val words = listOf("call", "dial", "contact", "helpline", "phone", "mobile", "whatsapp", "कॉल", "फोन", "फ़ोन")
        for (word in words) {
            assertEquals(listOf("5550 000001"), numbers("$word 5550 000001"), word)
            assertEquals(listOf("5550 000001"), numbers("$word us now 5550 000001"), word)
        }
        none("call us right now 5550 000001", "5550 000001")
    }

    @Test
    fun `a long run of digits is read in little time`() {
        val start = System.nanoTime()
        numbers("7".repeat(100_000))
        numbers("7 ".repeat(100_000))
        numbers("1800 ".repeat(100_000))
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000)
    }
}
