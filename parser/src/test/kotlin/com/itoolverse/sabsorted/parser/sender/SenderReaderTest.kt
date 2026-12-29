// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sender

import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.parser.SenderCheck
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.fixtures.corpus.senderKind
import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import java.time.Duration

class SenderReaderTest {
    @Test
    fun `empty, hidden and missing senders are unknown`() {
        listOf(null, "", "   ", "\t\n", "\u00A0\u00A0", "\u200B\u200E", "\u0000").forEachIndexed { case, sender ->
            assertKind(SenderKind.UNKNOWN, sender, "case $case")
        }
    }

    @Test
    fun `two letters, a hyphen and a code of 3 to 11 make a business header`() {
        listOf(
            "AX-NIL",
            "AX-NILABK",
            "AX-NILABKNILAB",
            "BV-NILABK-S",
            "AX-650001",
            "AX-650001-P",
            "ax-nilabk-s",
            "  AX-NILABK-T  ",
        ).forEach { assertKind(SenderKind.BUSINESS_HEADER, it, it) }
    }

    @Test
    fun `digits of 8 or fewer make a short code, with a leading plus and separators ignored`() {
        listOf("1", "650001", "65000123", "+650001", "650-001", "(650) 001", "65.00.01", "६५०००१").forEach {
            assertKind(SenderKind.SHORT_CODE, it, it)
        }
    }

    @Test
    fun `digits of 9 or more make a phone number`() {
        listOf(
            phoneSender(n = 1),
            foreignSender(n = 1),
            "650001234",
            "+91 55500 00001",
            "+91-55500-00001",
            "(0555) 000-001",
            "+९१५५५००००००१",
        ).forEach { assertKind(SenderKind.PHONE_NUMBER, it, it) }
    }

    @Test
    fun `anything else is an unrecognised header`() {
        listOf(
            "DEMOINFO",
            "Demo Alerts",
            "AX-NILABK-X",
            "AX-NI",
            "AX-NI-S",
            "AX-NILABKNILABK",
            "AX-NILABKNILABK-S",
            "A-NILABK",
            "AXY-NILABK",
            "A1-NILABK",
            "AX-NIL BK",
            "AX-NILABK-",
            "AX-NILABK-ST",
            "+DEMO",
            "650001a",
            "65+0001",
            "++650001",
            "+",
            "---",
            "AX-NIL\u0410BK-S",
            "AX-NIL\u200BABK-S",
        ).forEach { assertKind(SenderKind.UNRECOGNISED_HEADER, it, it) }
    }

    @Test
    fun `the ending gives the message type, in either case`() {
        mapOf(
            "AX-NILABK-P" to MessageType.PROMOTIONAL,
            "AX-NILABK-S" to MessageType.SERVICE,
            "AX-NILABK-T" to MessageType.TRANSACTIONAL,
            "AX-NILABK-G" to MessageType.GOVERNMENT,
            "ax-nilabk-g" to MessageType.GOVERNMENT,
            "AX-650001-P" to MessageType.PROMOTIONAL,
            "AX-NILABK" to MessageType.NONE,
            "AX-NILABK-X" to MessageType.NONE,
            "650001" to MessageType.NONE,
            "DEMOINFO" to MessageType.NONE,
        ).forEach { (sender, type) -> assertEquals(type, readSender(sender).type, sender) }
    }

    @Test
    fun `only a business header has a code, with its letter case kept`() {
        assertEquals("NilaBk", readSender("ax-NilaBk-s").code)
        assertEquals("650001", readSender("AX-६५०००१").code)
        listOf("650001", phoneSender(n = 1), "DEMOINFO", "AX-NILABK-X", "", null).forEachIndexed { case, sender ->
            assertNull(readSender(sender).code, "case $case")
        }
    }

    @Test
    fun `very long and broken senders are read in time`() {
        val cases =
            mapOf(
                "A".repeat(LONG) to SenderKind.UNRECOGNISED_HEADER,
                "9".repeat(LONG) to SenderKind.PHONE_NUMBER,
                " ".repeat(LONG) to SenderKind.UNKNOWN,
                "AX-" + "A".repeat(LONG) to SenderKind.UNRECOGNISED_HEADER,
                "\uD800" to SenderKind.UNRECOGNISED_HEADER,
                "AX-\uDC00BCD-S" to SenderKind.UNRECOGNISED_HEADER,
                "\uFFFD\uFFFD" to SenderKind.UNRECOGNISED_HEADER,
            )
        assertTimeoutPreemptively(Duration.ofSeconds(2)) {
            cases.entries.forEachIndexed { case, (sender, kind) -> assertKind(kind, sender, "case $case") }
        }
    }

    @Test
    fun `every practice sender has the kind that the practice set gives`() {
        val wrong =
            PracticeSet.all.filter { readSender(it.sms.sender).kind.name != senderKind(it.sms.sender).name }

        assertEquals(emptyList<String>(), wrong.map { it.id })
    }

    @Test
    fun `the check says what shape the sender has`() {
        listOf(false, true).forEach { mismatch ->
            assertEquals(SenderCheck.RECOGNISED, senderCheck(SenderKind.BUSINESS_HEADER, mismatch))
            listOf(SenderKind.UNRECOGNISED_HEADER, SenderKind.SHORT_CODE, SenderKind.UNKNOWN).forEach {
                assertEquals(SenderCheck.UNKNOWN_FORMAT, senderCheck(it, mismatch), it.name)
            }
        }
        assertEquals(SenderCheck.MISMATCH, senderCheck(SenderKind.PHONE_NUMBER, mismatch = true))
        assertNull(senderCheck(SenderKind.PHONE_NUMBER, mismatch = false))
    }

    private fun assertKind(
        kind: SenderKind,
        sender: String?,
        case: String,
    ) = assertEquals(kind, readSender(sender).kind, case)

    private companion object {
        const val LONG = 10_000
    }
}
