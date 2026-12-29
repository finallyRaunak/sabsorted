// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.brand

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.sender.readSender
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration

// Every brand and code here is made up.
class BrandDirectoryTest {
    private val bank =
        Brand(
            id = "example_bank",
            name = "Example Bank",
            otherNames = listOf("EXB", "Exbank", "Mango", "उदाहरण बैंक", "M&M Pay"),
            namesNotForText = setOf("Mango"),
        )
    private val codes =
        listOf("EXMPLA", "EXMPLB", "EXMPLC", "EXMPLD", "EXMPLE").map {
            SenderCode(it, bank.id, Category.MONEY, "https://bank.example/sms")
        }
    private val directory = BrandDirectory(listOf(bank), codes)

    private fun match(sender: String?) = directory.match(readSender(sender))

    private fun named(body: String) = directory.namedIn(MessageText.of(body))

    @Test
    fun `an exact code in a business header names the brand and its category`() {
        for (sender in listOf("AX-EXMPLA", "VM-EXMPLA-S", "ax-EXMPLA-t", "JD-EXMPLA-P")) {
            assertEquals("example_bank", match(sender)?.brand?.id, sender)
            assertEquals(Category.MONEY, match(sender)?.category, sender)
        }
    }

    @Test
    fun `five codes share one brand`() {
        for (code in codes) assertEquals(bank.id, match("AX-${code.code}-S")?.brand?.id, code.code)
    }

    @Test
    fun `a government ending names the brand but gives no category`() {
        assertEquals("example_bank", match("AX-EXMPLA-G")?.brand?.id)
        assertNull(match("AX-EXMPLA-G")?.category)
    }

    @Test
    fun `anything but the exact code in a business header is no match`() {
        val senders =
            listOf(
                "AX-EXMPL",
                "AX-EXMPLAA",
                "AX-EXMPL4",
                "AX-EXMPIA-S",
                "AX-EXMPLX-G",
                "AX-exmpla",
                "AX-Exmpla-S",
                "EXMPLA",
                "EXMPLA-S",
                "A1-EXMPLA",
                "AX-EXMPLA-X",
                "+910000000001",
                "56767",
                "",
                null,
            )
        for (sender in senders) assertNull(match(sender), sender.toString())
    }

    @Test
    fun `a name is found as whole words in any case`() {
        assertTrue(named("Your example bank card"))
        assertTrue(named("EXAMPLE BANK: update now"))
        assertTrue(named("Login to exbank."))
        assertTrue(named("आपका उदाहरण बैंक खाता"))
        assertTrue(named("Pay with M&M Pay today"))
    }

    @Test
    fun `a name is never part of a word or split across sentences`() {
        assertFalse(named("Counterexample Bank"))
        assertFalse(named("Example Banking"))
        assertFalse(named("myexbank.example"))
        assertFalse(named("Here is one example. Bank is closed"))
        assertFalse(named("nothing to see"))
        assertFalse(named(""))
    }

    @Test
    fun `a name of fewer than four letters counts only in capitals`() {
        assertTrue(named("Your EXB card"))
        assertFalse(named("Your exb card"))
        assertFalse(named("Your Exb card"))
    }

    @Test
    fun `a name marked as an ordinary word is never looked for`() {
        assertFalse(named("Mango is ripe"))
        assertFalse(named("MANGO"))
    }

    @Test
    fun `the empty directory knows nothing`() {
        assertNull(BrandDirectory.empty.match(readSender("AX-EXMPLA-S")))
        assertFalse(BrandDirectory.empty.namedIn(MessageText.of("Example Bank")))
    }

    @Test
    fun `a very long message is searched in time`() {
        assertTimeoutPreemptively(Duration.ofSeconds(2)) {
            for (body in listOf("example ".repeat(20_000), "EXB".repeat(30_000), "1".repeat(100_000))) {
                named(body)
            }
        }
    }
}
