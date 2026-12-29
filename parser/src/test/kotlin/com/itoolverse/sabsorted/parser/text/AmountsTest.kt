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

    @Test
    fun `a point with no digit before it is never read as whole rupees`() {
        none("Rs. .50", "Rs .50", "INR. .50", "₹ .50", ".50 rs", "debited by .50")
        check(5_000, "Rs.50", "रु.50", "Rs. 50")
    }

    private fun reads(
        expected: Long,
        body: String,
        stays: String? = null,
    ) {
        assertEquals(listOf(expected), paise(body), body)
        if (stays != null) assertEquals(1, words(body).count { it.text == stays && it.amount == null }, body)
    }

    @Test
    fun `a marker between two numbers takes the one that is money`() {
        reads(50_000, "Pay 500 rs 2 din mein", "2")
        reads(50_000, "Pay 500₹. 2 din", "2")
        reads(50_000, "Amount paid 500 Rs. 915550000001 pe call karein", "915550000001")
        reads(50_000, "OTP for payment of 500 Rs. 482913 hai", "482913")
        reads(50_000, "500 INR 482913 is your OTP", "482913")
        reads(50_000, "Order 4821 rupees 500 refunded", "4821")
        reads(50_000, "Account 4821 rupaye 500 jama", "4821")
        reads(50_000, "खाता 4821 रुपये 500 जमा", "4821")
        reads(50_000, "Code 482913 rupees 500 txn", "482913")
        reads(50_000, "500 रुपये 2 दिन", "2")
        reads(50_000, "1930 Rs 500", "1930")
    }

    @Test
    fun `the other ways of choosing between two numbers`() {
        reads(50_000, "Bill no. 4821 rs 500", "4821")
        reads(50_000, "Ref: #4821 Rs 500", "4821")
        reads(50_000, "XX-4821 rupees 500", "4821")
        reads(50_000, "Ref 4821 rupees 500", "4821")
        reads(50_050, "4821 rupees 500.50", "4821")
        reads(150_000, "1,500 rs 2 ko", "2")
        reads(50_000, "500 rs 30 mins", "30")
        reads(50_000, "500 rs 1800 123 4567", "1800")
        reads(50_000, "500 rs 27-12 ko", "27")
        reads(50_000, "500 rs 2GB", "2gb")
        reads(50_000, "500 rs 50% off", "50%")
        reads(180_000, "1930 Rs 1800")
        reads(50_000, "Call about your order. 500 rs 2 din", "2")
    }

    @Test
    fun `a count, a time or a phone number after the marker wins over a name before`() {
        reads(50_000, "spend on card 500 rs 2 din", "2")
        reads(50_000, "spend on card 500 rs 915550000001", "915550000001")
        reads(50_000, "card 500 rs 1800 123 4567", "1800")
        reads(50_000, "Order 4821 rupees 500 refunded", "4821")
        reads(50_000, "OTP for payment of 500 Rs. 482913 hai", "482913")
    }

    @Test
    fun `a reference, a time or a code before the marker is not the money`() {
        reads(50_000, "Card ending 4821 Rs 500 min due, pay by 5 Jan", "4821")
        reads(180_000, "Your card ending 4821 Rs 1800 27-12-26 debited", "4821")
        reads(180_000, "Ref 4821 Rs 1800 27-12", "4821")
        reads(186_000, "A/c ending 4821 Rs 1860 2 items", "4821")
        reads(50_000, "Spent at 10.30 Rs 500 on card", "10.30")
        reads(50_000, "Txn on 27.12 Rs 500 debited", "27.12")
        reads(500_000, "OTP for txn at 10:30 Rs 5000 is 482913", "482913")
        reads(250_000, "482913 is OTP for purchase on 27-12-26 Rs 2500", "482913")
        reads(500_000, "OTP 482913 Rs 5000 txn", "482913")
    }

    @Test
    fun `when neither number can be the money a prefix marker takes the one after`() {
        reads(200, "order 4821 rs 2 din", "4821")
        none("order 4821 rupees 2 din", "XX-4821 रुपये 30 मिनट")
    }

    @Test
    fun `a point between the rupee sign and a whole amount is read`() {
        check(50_000, "₹.500", "₹.500/-", "Rs.500")
        check(120_000, "₹.1,200")
        none("₹.50", "Rs. .50")
    }

    @Test
    fun `a marker before a new sentence stays with the number before it`() {
        reads(50_000, "Txn of 500 INR. 2 left", "2")
    }

    @Test
    fun `a day of a month after debited by is no amount`() {
        none("debited by 27 Dec", "credited by 2 जनवरी")
        check(50_000, "debited by 500 on 27 Dec")
    }

    @Test
    fun `a small number directly before Cr may mean crore and is no amount`() {
        none("₹2 Cr", "Rs 1.5 Cr", "Rs2Cr", "Win Rs. 99 Cr", "2 rupees Cr")
        check(5_000, "Rs 50.00 Cr")
        check(50_000, "Rs 500 Cr")
        check(10_000, "Rs 100 Cr")
        check(200, "Rs 2 Dr")
    }
}
