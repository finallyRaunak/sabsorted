// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LinkSignsTest {
    private val suspicious = setOf(Warning.SUSPICIOUS_LINK)

    private fun warned(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertEquals(suspicious, warningsOf(body), "case $case") }

    private fun quiet(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertEquals(emptySet<Warning>(), warningsOf(body), "case $case") }

    @Test
    fun `a bare IP number is odd`() {
        warned("See http://192.0.2.7/pay", "See http://3221225991/pay")
        quiet("See http://v1.2.nila.example/pay", "Version 1.2.3.4 is out")
    }

    @Test
    fun `an at sign before the host is odd`() {
        warned("See http://nila-bank.example@other.example/a")
        quiet("Mail me at name@nila.example")
    }

    @Test
    fun `two scripts in one part of a host name are odd`() {
        // The second letter of the first name is Cyrillic.
        warned("See http://n\u0456la.example/a", "See https://nil\u03B1.example/a")
        quiet("See http://nila.example/a", "See https://दुकान.example/a", "पूरा पता: nila.exampleपर देखें")
    }

    @Test
    fun `a word of an Indian script written against a link is no sign`() {
        quiet(
            "பார்க்கவும்nila.example/a",
            "www.nila.exampleக்கு செல்லவும்",
            "দেখুনhttps://nila.example/a",
            "দেখুনwww.nila.example",
        )
    }

    @Test
    fun `an encoded name is odd`() {
        warned("See http://xn--nil-8cd.example/a", "See https://shop.xn--p1ai.example")
        quiet("See http://taxn--a.example/a")
    }

    @Test
    fun `an app file is odd`() = warned("Get https://files.example/bank.apk")

    @Test
    fun `a shortener is odd except from a business or a saved contact`() {
        val names = shortenerNames()
        assertTrue(names.size >= 8)
        val body = "See https://${names.first()}/demo today"
        warned(body, "See https://www.${names.last().uppercase()}/demo")
        assertEquals(suspicious, warningsOf(body, SenderKind.SHORT_CODE))
        assertEquals(emptySet<Warning>(), warningsOf(body, SenderKind.BUSINESS_HEADER))
        val friend = SenderFacts(savedContact = Known.YES, wroteTo = Known.NO)
        assertEquals(emptySet<Warning>(), warningsOf(body, facts = friend))
        quiet("See https://my${names.first()}/demo")
    }

    private fun shortenerNames(): List<String> =
        javaClass
            .getResourceAsStream("/com/itoolverse/sabsorted/parser/link-shorteners.txt")!!
            .bufferedReader()
            .readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }

    @Test
    fun `the same notice warns in no language`() {
        val notices =
            listOf(
                "Water supply stops on Sunday for tank cleaning. Details https://ward.example/w or call ${phoneSender(
                    n = 1,
                )}",
                "रविवार को टंकी की सफाई के लिए पानी बंद रहेगा। जानकारी https://ward.example/w या ${phoneSender(n = 1)}",
                "রবিবার ট্যাংক পরিষ্কারের জন্য জল বন্ধ থাকবে। বিস্তারিত https://ward.example/w বা ${phoneSender(
                    n = 1,
                )}",
                "ஞாயிறு தொட்டி சுத்தம் செய்ய தண்ணீர் நிறுத்தப்படும். விவரம் https://ward.example/w அல்லது ${phoneSender(
                    n = 1,
                )}",
            )
        notices.forEachIndexed { case, body ->
            assertEquals(null, patternOf(body), "case $case")
            assertEquals(emptySet<Warning>(), warningsOf(body), "case $case")
        }
    }
}
