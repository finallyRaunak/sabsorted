// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LinksTest {
    private fun links(body: String) = linksIn(MessageText.of(body))

    private fun hosts(body: String) = links(body).map { it.host }

    private fun covered(body: String): List<List<String>> {
        val text = MessageText.of(body)
        return linksIn(text).map { link -> link.words.map { text.words[it].text } }
    }

    @Test
    fun `a scheme, www or a listed domain ending makes a link`() {
        assertEquals(listOf("nila.example"), hosts("Open http://nila.example now"))
        assertEquals(listOf("nila.example"), hosts("Open HTTPS://Nila.Example/Pay."))
        assertEquals(listOf("www.nila.zzz"), hosts("see www.nila.zzz today"))
        assertEquals(listOf("nila.co.in"), hosts("visit nila.co.in, then wait"))
        assertEquals(listOf("nila.example"), hosts("Click:nila.example/x"))
        assertEquals(listOf("nila.com"), hosts("(nila.com)"))
        assertEquals(listOf("kyc-nila.xn--p1ai"), hosts("kyc-nila.xn--p1ai"))
        assertEquals(listOf("a.example", "b.example"), hosts("a.example and b.example."))
    }

    @Test
    fun `an address with a scheme may be a bare number`() {
        assertEquals(listOf("192.0.2.7"), hosts("http://192.0.2.7/a.apk"))
    }

    @Test
    fun `the path, the port and user information are told apart`() {
        val link = links("https://nila.example@pay.example:8080/get/App.apk?x=1#y.").single()
        assertEquals("pay.example", link.host)
        assertEquals("/get/App.apk", link.path)
        assertTrue(link.hasUserInfo)
        val plain = links("nila.example?q=a@b").single()
        assertEquals("", plain.path)
        assertFalse(plain.hasUserInfo)
        assertTrue(links("www.nila.com@pay.example").single().hasUserInfo)
        assertTrue(links("nila.com@pay.example/login").single().hasUserInfo)
    }

    @Test
    fun `a link's range covers all of its words`() {
        assertEquals(
            listOf(listOf("https", "kyc", "nila", "example", "a", "482915")),
            covered("Go https://kyc-nila.example/a-482915 now"),
        )
        assertEquals(listOf(listOf("nila", "example")), covered("at nila.example."))
    }

    @Test
    fun `handles, addresses, numbers and missing spaces are not links`() {
        val bodies =
            listOf(
                "pay nila@okbank",
                "mail care@nila.example",
                "mail nila.kumar@okbank",
                "Rs.500.Pay now",
                "1.2.3 and 5,000.00",
                "OTP is 482915.Do not share",
                "OTP is 482915.do not share",
                "Your code is A7B92K.Do not share",
                "Amount due.Rs 500",
                "Order placed.In transit",
                "e.g. this, i.e. that, at 7 p.m.",
                "nila.zzz",
                "http:// and www. alone",
                "wait...in a moment",
                "-nila-.example",
                "Is it 482915.do?",
                "write to care@nila.example?",
            )
        for (body in bodies) assertEquals(emptyList<String>(), hosts(body), body)
    }

    @Test
    fun `a bare name after a code is not a link, with or without a path`() {
        val bodies =
            listOf(
                "4829.Do/not share",
                "482915.do/not",
                "4829.in/case",
                "A7B92K.do not share",
                "X9K2.in the app",
                "482915.Do",
                "due.Rs",
            )
        for (body in bodies) assertEquals(emptyList<String>(), hosts(body), body)
        assertEquals(listOf("nila24.in"), hosts("open nila24.in now"))
    }

    @Test
    fun `a link is bare without a scheme, www and a path`() {
        for (body in listOf("nila.example", "at nila24.in.")) assertTrue(links(body).single().isBare, body)
        val others =
            listOf(
                "http://nila.example",
                "www.nila.example",
                "nila.example/x",
                "nila.example/",
                "www.nila.example@pay.example",
            )
        for (body in others) assertFalse(links(body).single().isBare, body)
    }

    @Test
    fun `a word glued after a bare name is not part of it`() {
        for (body in listOf(
            "nila-bank.example.Do not share",
            "nila-bank.example.Please hurry",
            "nila-bank.example.zzz",
        )) {
            assertEquals(listOf("nila-bank.example"), hosts(body), body)
        }
        assertEquals(listOf(listOf("nila", "bank", "example")), covered("nila-bank.example.Please hurry"))
    }

    @Test
    fun `a host and a path end where Latin letters meet Devanagari letters`() {
        for (body in listOf("अभीnila.example", "nila.exampleपर", "nila.example/kycपर", "http://nila.exampleपर")) {
            assertEquals(listOf("nila.example"), hosts(body), body)
        }
        assertEquals("/kyc", links("nila.example/kycपर").single().path)
    }

    @Test
    fun `letters of other scripts that look Latin stay in the host`() {
        for (host in listOf("n\u0456la.example", "nil\u03b1.example")) assertEquals(listOf(host), hosts(host))
    }

    @Test
    fun `quotes and markup after a link are not part of it`() {
        for (mark in listOf("\u201d", "\u2019", "\u2026", "*", "_", "~")) {
            assertEquals("/x", links("nila.example/x$mark").single().path, mark)
            assertEquals("/x", links("http://nila.example/x$mark").single().path, mark)
            assertEquals(listOf("nila.example"), hosts("http://nila.example$mark"), mark)
            assertEquals(listOf("nila.example"), hosts("nila.example$mark"), mark)
        }
    }

    @Test
    fun `numbers written after points and short words are not links`() {
        val bodies =
            listOf(
                "Ref.no.482915",
                "txn.ref.no.482915773",
                "order.id.48291",
                "Consumer no.in.48291",
                "Ref.no.Please keep",
                "bill.no.Your copy",
                "customer.id.Share it",
                "nila.example.482915",
            )
        for (body in bodies) assertEquals(emptyList<String>(), hosts(body), body)
    }

    @Test
    fun `a name in capitals with a digit is a link when a path follows`() {
        assertEquals(listOf("nila24.in"), hosts("NILA24.IN/KYC"))
        assertEquals(emptyList<String>(), hosts("NILA24.IN today"))
    }

    @Test
    fun `a bare name ending in no or id is no link`() {
        val bodies =
            listOf(
                "A/c.no.XX4821",
                "Ac.no.XX4821",
                "Cons.no 12345",
                "emp.id.TS4821",
                "Ref.no 482915",
                "txn.id 4829",
                "Consumer.no: 44",
                "Mob.no 98",
                "call PH.NO 98",
                "see nila.no today",
                "Consumer no.in.48291",
                "no.in.Please keep",
            )
        for (body in bodies) assertEquals(emptyList<String>(), hosts(body), body)
        for (body in listOf("https://nila.no", "www.nila.no", "shop.id/offer", "see ref.no/x")) {
            assertEquals(1, hosts(body).size, body)
        }
    }

    @Test
    fun `hostile text is read in little time`() {
        val bodies =
            listOf(
                "a.".repeat(100_000),
                "http://".repeat(20_000),
                "@".repeat(100_000),
                "a.in ".repeat(20_000),
                "-.".repeat(5_000),
            )
        val start = System.nanoTime()
        for (body in bodies) repeat(5) { links(body) }
        assertTrue((System.nanoTime() - start) / 1_000_000 < 3_000)
    }
}
