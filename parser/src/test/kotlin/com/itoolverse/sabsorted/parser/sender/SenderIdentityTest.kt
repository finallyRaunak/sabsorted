// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sender

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SenderIdentityTest {
    @Test
    fun `a business sender is its code and ending, without the operator letters or letter case`() {
        assertEquals("BUSINESS_HEADER:NILABK-P", senderIdentity("AX-NILABK-P"))
        assertEquals(senderIdentity("AX-NILABK-P"), senderIdentity(" bv-nilabk-p "))
    }

    @Test
    fun `another ending or none is another sender`() {
        assertNotEquals(senderIdentity("AX-NILABK-P"), senderIdentity("AX-NILABK-T"))
        assertNotEquals(senderIdentity("AX-NILABK-P"), senderIdentity("AX-NILABK"))
        assertEquals("BUSINESS_HEADER:NILABK", senderIdentity("AX-NILABK"))
    }

    @Test
    fun `the kind is part of the identity`() {
        assertNotEquals(senderIdentity("AX-650001"), senderIdentity("650001"))
        assertEquals("SHORT_CODE:650001", senderIdentity("650001"))
        assertEquals("SHORT_CODE:650001", senderIdentity("+650-001"))
    }

    @Test
    fun `a phone number keeps its plus and digits only`() {
        assertEquals("PHONE_NUMBER:+915550000001", senderIdentity(" +91 (55500) 00-001 "))
        assertEquals("PHONE_NUMBER:+915550000001", senderIdentity("+९१५५५००००००१"))
        assertEquals("PHONE_NUMBER:05550000001", senderIdentity("05550-000001"))
        assertNotEquals(senderIdentity("+915550000001"), senderIdentity("915550000001"))
    }

    @Test
    fun `a number has one identity however it is written`() {
        val plain = senderIdentity("+915550000001")
        listOf(
            "(+91) 55500 00001",
            "[+91] 55500/00001",
            "\u202A+91 55500 00001\u202C",
            "\u2066+91\u200F5550000001\u2069",
            "\uFEFF+91\u00005550000001",
            "\uFF0B91\uFF0855500\uFF09\uFF0D00001",
            "+91\u201155500\u221200001",
        ).forEachIndexed { case, sender -> assertEquals(plain, senderIdentity(sender), "case $case") }
        assertEquals("SHORT_CODE:650001", senderIdentity("\u200E650001\u200E"))
    }

    @Test
    fun `only the letters a to z are upper-cased`() {
        assertNotEquals(senderIdentity("DEMOINFO"), senderIdentity("DEMO\u0131NFO"))
        assertNotEquals(senderIdentity("DEMOSS"), senderIdentity("DEMO\u00DF"))
        assertEquals("UNRECOGNISED_HEADER:DEMO\u00DF", senderIdentity("demo\u00DF"))
    }

    @Test
    fun `digits of another script in a name stay as they are`() {
        assertEquals("UNRECOGNISED_HEADER:AX-NILAB१", senderIdentity("ax-nilab१"))
        assertNotEquals(senderIdentity("AX-NILAB1"), senderIdentity("AX-NILAB१"))
        assertNotEquals(senderIdentity("AX-NILAB1"), senderIdentity("AX-NILAB１"))
    }

    @Test
    fun `other sender text is trimmed and upper-cased`() {
        assertEquals("UNRECOGNISED_HEADER:DEMO ALERTS", senderIdentity("  Demo Alerts "))
        assertEquals("UNRECOGNISED_HEADER:AX-NILABK-X", senderIdentity("ax-nilabk-x"))
    }

    @Test
    fun `an empty or hidden sender has no identity`() {
        listOf(null, "", "   ", "\u200B").forEachIndexed { case, sender ->
            assertNull(senderIdentity(sender), "case $case")
        }
    }
}
