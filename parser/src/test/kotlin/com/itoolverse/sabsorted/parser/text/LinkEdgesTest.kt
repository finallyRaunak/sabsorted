// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import com.itoolverse.sabsorted.parser.spam.isOddLink
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LinkEdgesTest {
    private fun links(body: String) = linksIn(MessageText.of(body))

    private fun hosts(body: String) = links(body).map { it.host }

    @Test
    fun `Indian writing against a bare address is no part of the host`() {
        assertEquals(listOf("nila.example"), hosts("nila.exampleএ দেখুন"))
        assertEquals(listOf("nila.example"), hosts("nila.exampleல் பார்க்கவும்"))
        assertEquals(listOf("nila.example"), hosts("দেখুনnila.example"))
        assertEquals(listOf("nila.example"), hosts("nila.exampleપર"))
    }

    @Test
    fun `a bracketed IPv6 address is a link, and an odd one`() {
        val link = links("Open http://[2001:db8::1]/a.html now").single()
        assertEquals("2001:db8::1", link.host)
        assertEquals("/a.html", link.path)
        assertTrue(isOddLink(link))
        assertEquals("2001:db8::1", links("http://[2001:db8::1]:8080").single().host)
        assertEquals(emptyList<String>(), hosts("http://[] and http://[abc]"))
    }

    @Test
    fun `a to after a missing space is not the ending of a long name`() {
        assertEquals(listOf("nila-bank.example"), hosts("Visit nila-bank.example.to verify"))
        assertEquals(listOf("nila.to"), hosts("Visit nila.to now"))
        assertEquals(listOf("a.nila.to"), hosts("Visit a.nila.to/x now"))
    }

    @Test
    fun `a six digit code and a year are not one toll free number`() {
        val text = MessageText.of("OTP 180045 2026")
        assertEquals(emptyList<IntRange>(), callBackNumbersIn(text))
        assertEquals(1, callBackNumbersIn(MessageText.of("Ring 1800 555 0199")).size)
        assertEquals(1, callBackNumbersIn(MessageText.of("Call 180045 6789")).size)
    }

    @Test
    fun `numbers and initials before a to make no link`() {
        listOf("Rs 3.5.to 4", "version 2.0.to", "H.No.12.to 14").forEach {
            assertEquals(emptyList<String>(), hosts(it), it)
        }
        assertEquals(listOf("my.nila.to"), hosts("visit my.nila.to"))
    }

    @Test
    fun `a toll free start is a number to call unless a year follows`() {
        fun numbers(body: String) = callBackNumbersIn(MessageText.of(body)).size
        assertEquals(1, numbers("Toll free 180030 0123"))
        assertEquals(1, numbers("OTP के लिए हेल्पलाइन 180012 3456"))
        assertEquals(1, numbers("लॉगिन ओटीपी की मदद: हेल्पलाइन 180012 3456"))
        assertEquals(1, numbers("180030 0123"))
        assertEquals(0, numbers("OTP 186012 1999"))
    }
}
