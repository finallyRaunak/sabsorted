// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.brand

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import com.itoolverse.sabsorted.parser.sender.readSender
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The check for anyone who edits `brands.tsv` or `sender-codes.tsv`: a wrong line is named by its number. */
class BrandFileTest {
    private val brandLines = "# brands\nexample_bank\tExample Bank\tExample Bk|!Mango\n"
    private val brands = BrandFile.brands(brandLines, "brands.tsv")

    private fun codes(lines: String) = BrandFile.codes(lines, "sender-codes.tsv", brands)

    private fun brandError(line: String) =
        assertThrows(IllegalArgumentException::class.java) { BrandFile.brands(brandLines + line, "brands.tsv") }.message

    private fun codeError(line: String) =
        assertThrows(IllegalArgumentException::class.java) {
            codes("# codes\nEXMPLB\texample_bank\tMONEY\thttps://bank.example/sms\n$line")
        }.message

    @Test
    fun `the bundled files are read without a wrong line`() {
        val bundledBrands = BrandFile.bundledBrands()
        val bundledCodes = BrandFile.bundledCodes(bundledBrands)
        assertTrue(bundledBrands.isNotEmpty())
        assertTrue(bundledCodes.isNotEmpty())
    }

    @Test
    fun `the bundled directory names a listed code`() {
        val match = BrandDirectory.bundled.match(readSender("AX-HDFCBK-T"))
        assertEquals("hdfc", match?.brand?.id)
        assertEquals(Category.MONEY, match?.category)
    }

    @Test
    fun `a broken or missing file gives the empty directory`() {
        val broken = BrandDirectory.orEmpty { BrandDirectory(BrandFile.brands("no_name", "brands.tsv"), emptyList()) }
        val missing = BrandDirectory.orEmpty { checkNotNull<BrandDirectory>(null) { "brands.tsv is missing" } }
        assertSame(BrandDirectory.empty, broken)
        assertSame(BrandDirectory.empty, missing)
    }

    @Test
    fun `the bundled names include Hindi ones, and Union Bank counts only in full`() {
        val directory = BrandDirectory.bundled

        fun named(body: String) = directory.namedIn(MessageText.of(body))
        for (body in listOf("आपका एसबीआई खाता", "भारतीय स्टेट बैंक", "पेटीएम केवाईसी", "Union Bank of India")) {
            assertTrue(named(body), body)
        }
        assertFalse(named("the union bank staff met today"))
        assertNull(directory.match(readSender("AX-BOBSMS-S"))?.category)
    }

    @Test
    fun `a brand line gives its names, and an exclamation mark is not part of a name`() {
        val brand = brands.single()
        assertEquals("example_bank", brand.id)
        assertEquals("Example Bank", brand.name)
        assertEquals(listOf("Example Bk", "Mango"), brand.otherNames)
        assertEquals(setOf("Mango"), brand.namesNotForText)
    }

    @Test
    fun `the other names may be left out`() {
        for (line in listOf("second\tSecond Bank", "second\tSecond Bank\t")) {
            assertTrue(
                BrandFile
                    .brands(line, "brands.tsv")
                    .single()
                    .otherNames
                    .isEmpty(),
            )
        }
    }

    @Test
    fun `a file saved with Windows line ends and a byte order mark is read`() {
        val windows = "\uFEFF# codes\r\nEXMPLB\texample_bank\t-\thttps://bank.example/sms\r\n\r\n"
        val code = codes(windows).single()
        assertEquals("EXMPLB", code.code)
        assertNull(code.category)
        assertEquals("https://bank.example/sms", code.source)
    }

    @Test
    fun `a code seen in a real message is listed with the word received`() {
        assertEquals("received", codes("EXMPLB\texample_bank\t-\treceived").single().source)
        for (source in listOf("Received", "received by me", "receive")) {
            assertEquals("sender-codes.tsv line 3", codeError("EXMPLC\texample_bank\tMONEY\t$source"), source)
        }
    }

    @Test
    fun `the bundled State Bank of India codes name the bank, and nothing that only looks like one`() {
        val directory = BrandDirectory.bundled
        val senders = listOf("AD-SBIMFD-S", "VK-SBICRD-T", "BP-SBICGV-S", "AX-SBIBNK-S", "BT-SBIPSG-T")
        for (sender in senders) {
            assertEquals("State Bank of India", directory.match(readSender(sender))?.brand?.name, sender)
        }
        for (sender in listOf("AD-SBIMFB-S", "AD-SBIBNKX-S", "AD-sbimfd-S", "SBIBNK", phoneSender(n = 1))) {
            assertNull(directory.match(readSender(sender)), sender)
        }
    }

    @Test
    fun `lines added to the files are matched with no code change`() {
        val added = BrandFile.brands(brandLines + "new_shop\tNew Shop", "brands.tsv")
        val newCodes =
            BrandFile.codes("NEWSHP\tnew_shop\tORDERS\thttps://shop.example/sms", "sender-codes.tsv", added)
        val directory = BrandDirectory(added, newCodes)
        val match = directory.match(readSender("VM-NEWSHP-S"))
        assertNotNull(match)
        assertEquals("new_shop", match?.brand?.id)
        assertEquals(Category.ORDERS, match?.category)
        assertTrue(directory.namedIn(MessageText.of("Your New Shop parcel")))
    }

    @Test
    fun `a wrong brand line is named by file and line number only`() {
        val wrong =
            listOf(
                "no_name",
                "Bad Id\tSecond Bank",
                "second\t ",
                "second\t!",
                "second\tSecond Bank\tOther|!",
                "second\tSecond Bank\tOther\textra",
                "second Second Bank",
                "example_bank\tSecond Bank",
                "second\t₹500 Club",
                "second\tSecond Bank\tRs 500 Club",
                "second\tA.B. Bank",
            )
        for (line in wrong) assertEquals("brands.tsv line 3", brandError(line), line)
    }

    @Test
    fun `a wrong code line is named by file and line number only`() {
        val source = "https://bank.example/sms"
        val wrong =
            listOf(
                "EXMPLC\texample_bank\tMONEY",
                "EXMPLC\texample_bank\tMONEY\t$source\textra",
                "EXMPLC\tno_such_brand\tMONEY\t$source",
                "EXMPLC\texample_bank\tOTP\t$source",
                "EXMPLC\texample_bank\tmoney\t$source",
                "EXMPLC\texample_bank\tMONEY\thttp://bank.example/sms",
                "EXMPLC\texample_bank\tMONEY\thttps://",
                "EX\texample_bank\tMONEY\t$source",
                "AX-EXMPLC\texample_bank\tMONEY\t$source",
                "EXMPLB\texample_bank\t-\t$source",
            )
        for (line in wrong) assertEquals("sender-codes.tsv line 3", codeError(line), line)
    }
}
