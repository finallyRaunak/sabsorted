// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.search

import com.itoolverse.sabsorted.data.derived.ExtractedValueRow
import com.itoolverse.sabsorted.data.derived.ValueName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTextTest {
    private fun words(text: String) = searchText(text).split(' ').filter(String::isNotEmpty)

    private fun assertHolds(
        text: String,
        vararg expected: String,
    ) = assertTrue("missing from ${words(text)}", words(text).containsAll(expected.toList()))

    @Test
    fun caseAndEveryPunctuationAndSymbolMakeWayForSpaces() {
        assertEquals("pay ₹500 now", listOf("pay", "500", "now"), words("Pay ₹500, NOW!"))
        assertEquals("danda", listOf("नमस्ते", "जी"), words("नमस्ते। जी॥"))
        assertEquals("emoji and lines", listOf("a", "b", "c"), words("a\uD83C\uDF89b\r\n\"c\"*()-:^"))
    }

    @Test
    fun hindiVowelMarksStayInTheirWordAndSpellingsComeTogether() {
        assertEquals("marks", listOf("किराया"), words("किराया"))
        assertEquals("nukta, joined", words("फरवरी"), words("\u095Eरवरी"))
        assertEquals("nukta, apart", words("फरवरी"), words("फ\u093Cरवरी"))
        assertEquals("chandrabindu", words("चांद"), words("चाँद"))
        assertEquals("joiners", words("क्ष"), words("क्\u200Dष"))
        assertEquals("composed form", words("caf\u00E9"), words("cafe\u0301"))
    }

    @Test
    fun digitsOfAnyScriptBecomeOrdinaryOnes() {
        assertEquals(listOf("123", "450"), words("१२३ ٤٥٠"))
    }

    @Test
    fun groupedNumbersAreOneWordAndEmptyPaiseAreDropped() {
        assertEquals("Indian", listOf("123456"), words("1,23,456"))
        assertEquals("western", listOf("1234567"), words("1,234,567"))
        assertEquals("paise", listOf("rs", "1240"), words("Rs 1,240.00."))
        assertEquals("real paise", listOf("1240", "50"), words("1,240.50"))
        assertEquals("a year after a comma", listOf("12", "2026"), words("12,2026"))
    }

    @Test
    fun maskedNumbersAndGluedCurrencyAreAlsoStoredAsTheirDigits() {
        assertHolds("A/c XX1234", "xx1234", "1234")
        assertHolds("card xxxx9876", "9876")
        assertHolds("INR1,240 and Rs500", "1240", "500")
    }

    @Test
    fun phoneNumbersAreAlsoStoredAsTheirLastTenDigits() {
        assertHolds("Call +91 98765-43210.", "98765", "9876543210")
        assertHolds("Call 919876543210", "919876543210", "9876543210")
        assertHolds("(+91) 98765 43210", "9876543210")
    }

    @Test
    fun nothingToSearchForGivesAnEmptyText() {
        assertEquals("", searchText(""))
        assertEquals("", searchText(" \"*:()- ।₹ "))
    }

    @Test
    fun extractedValuesAreStoredAsAPersonMayTypeThem() {
        val values =
            listOf(
                ExtractedValueRow(1, ValueName.AMOUNT, 0, numberValue = 124_000),
                ExtractedValueRow(1, ValueName.BALANCE, 0, numberValue = 12_345_605),
                ExtractedValueRow(1, ValueName.ACCOUNT_DIGITS, 0, textValue = "4321"),
                ExtractedValueRow(1, ValueName.PAYEE, 0, textValue = "Demo Store"),
                ExtractedValueRow(1, ValueName.DUE_DATE, 0, textValue = "2026-03-05"),
                ExtractedValueRow(1, ValueName.CODE, 0, textValue = "777111"),
                ExtractedValueRow(1, ValueName.DELIVERY_DATE, 0, textValue = "not a date"),
            )

        assertEquals(
            "1240 123456 05 4321 demo store march 2026 मार्च example bank",
            searchExtra(values, "Example Bank"),
        )
        assertEquals("", searchExtra(emptyList(), null))
    }
}
