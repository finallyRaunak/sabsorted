// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AmountsTest {
    private fun words(body: String) = MessageText.of(body).words

    private fun paise(body: String) = words(body).mapNotNull { it.amount?.paise }

    private fun check(
        expected: Long,
        vararg bodies: String,
    ) {
        for (body in bodies) assertEquals(listOf(expected), paise(body), body)
    }

    private fun none(vararg bodies: String) {
        for (body in bodies) assertEquals(emptyList<Long>(), paise(body), body)
    }

    @Test
    fun `every currency marker is read before and after a number`() {
        for (marker in listOf("rs", "rs.", "inr", "₹", "rupees", "rupaye", "रु", "रुपये", "रुपए")) {
            check(50_000, "$marker 500", "$marker 500 ok", "500 $marker", "x ${marker}500", "500${marker.trimEnd('.')}")
        }
        check(50_000, "Rs:500", "INR: 500", "Rs.500.", "₹५००")
    }

    @Test
    fun `an amount with its marker is one word`() {
        assertEquals(listOf("paid", "rs. 500", "now"), words("Paid Rs. 500 now").map { it.text })
        assertEquals(listOf("500 rupees", "due"), words("500 rupees due").map { it.text })
    }

    @Test
    fun `a slash and hyphen mark an amount`() {
        check(50_000, "500/-", "pay 500 /- now")
        assertEquals("500/-", words("500/- only").first().text)
    }

    @Test
    fun `Indian, international and no grouping are read`() {
        check(12_450_075, "Rs.1,24,500.75", "Rs 124,500.75", "INR 124500.75")
    }

    @Test
    fun `lakh and crore multiply`() {
        check(50_000_000, "₹ 5 lakh", "Rs 5 lac", "5 लाख रुपये", "Rs5lakh", "Rs 5 lakhs")
        check(2_500_000_000, "2.5 crore rupees", "₹2.5 करोड़")
        assertEquals("₹ 5 lakh", words("₹ 5 lakh").single().text)
        none("5 lakh people")
    }

    @Test
    fun `Cr and Dr after an amount are not part of it`() {
        check(50_000, "Rs 500 Cr", "Rs.500Cr", "Rs 500 Dr")
        assertEquals(listOf("rs 500", "cr"), words("Rs 500 Cr").map { it.text })
        assertEquals(listOf("rs500", "dr"), words("Rs500Dr").map { it.text })
    }

    @Test
    fun `a number directly after debited or credited by or with is an amount`() {
        check(50_000, "A/C XX1234 debited by 500.0", "debited with 500", "credited by: 500", "Credited with 500")
        none("debited on 500", "debited by 27-12-26", "debited by 27/12/26", "debited by you 500")
    }

    @Test
    fun `zero is an amount`() {
        check(0, "₹०", "Rs 0.00")
    }

    @Test
    fun `numbers without a marker are not amounts`() {
        none("482915", "A/c XX4821", "on 27.12.2026", "50% off", "Rs XX4821", "Rs **4821", "rs 1,2,3", "Rs 1.234")
    }

    @Test
    fun `a marker between two numbers belongs to the one after it`() {
        assertEquals(listOf("1930", "rs 500"), words("1930 Rs 500").map { it.text })
    }

    @Test
    fun `a marker does not reach across a sentence`() {
        none("Pay in rupaye. 500 came", "rs\n500")
    }

    @Test
    fun `an amount too large for paise is a plain word`() {
        val huge = "9".repeat(40)
        none("Rs $huge", "Rs 99999999999999999 crore")
        assertEquals(listOf("rs", huge), words("Rs $huge").map { it.text })
    }

    @Test
    fun `a marker spelled as a word belongs to the number before it`() {
        check(50_000, "500 रुपये 2 दिन में", "500 rupaye 2 din me", "500 rupees 2 items", "500 रुपए. 2 items")
        check(50_000, "Paid 500 rupees. 2 items")
        assertEquals(listOf("500 rupees", "2"), words("500 rupees 2").map { it.text })
    }
}
