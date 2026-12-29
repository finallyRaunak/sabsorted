// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.money.findMovement
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RefundFinderTest {
    private fun find(
        body: String,
        sender: SenderKind = SenderKind.BUSINESS_HEADER,
    ): Match? {
        val text = MessageText.of(body)
        return findRefund(text, findMovement(text, sender), sender)
    }

    private fun refunds(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertNotNull(find(body), "case $case") }

    private fun none(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertNull(find(body), "case $case") }

    @Test
    fun `each refund word with an amount is a refund`() {
        val words =
            listOf("refund", "refunded", "reversal", "reversed", "रिफंड", "पैसे वापस", "paise wapas", "paisa wapas")
        refunds(*words.map { "Rs 899 $it for your item" }.toTypedArray())
    }

    @Test
    fun `each progress word stands in for an amount`() {
        val words =
            listOf(
                "initiated",
                "processed",
                "complete",
                "completed",
                "issued",
                "credited",
                "शुरू",
                "जमा",
                "हो गया",
                "shuru",
                "ho gaya",
            )
        refunds(*words.map { "Your refund is $it" }.toTypedArray())
    }

    @Test
    fun `a refund credited to an account is a refund`() {
        refunds("Refund of Rs 899 for order 7690 credited to your a/c.")
    }

    @Test
    fun `a refund that only may happen is none`() {
        none(
            "If failed, amount will be reversed",
            "Rs 500 debited from a/c XX4821. If failed, amount will be reversed.",
            "In case of cancellation Rs 500 refund is issued",
            "अगर रद्द हुआ तो ₹500 रिफंड होगा",
            "यदि रद्द हुआ तो ₹500 रिफंड होगा",
            "Agar cancel hua to Rs 500 refund milega",
            "Full refund if not happy, only Rs 99",
            "Rs 500 debited from a/c XX4821, it will be reversed in 3 days",
            "Money back guarantee on Rs 500",
            "Refund policy updated",
        )
        refunds("Your refund of Rs 500 will be issued soon")
    }

    @Test
    fun `a person asking for money back is no refund`() {
        assertNull(find("Send my 500 rs back, I want a refund", SenderKind.PHONE_NUMBER))
    }

    @Test
    fun `talk about refunds is no refund`() {
        none(
            "Flat Rs 200 off, full refund within 7 days",
            "Flat Rs 200 off, refund within 7 days",
            "Non-refundable ticket. No refund",
            "Rs 500 debited from a/c XX4821. For refund queries call 1800 000 0000",
            "Rs 500 debited from a/c XX4821. If failed it will automatically be reversed",
            "Rs 500 debited from a/c XX4821. It will automatically be reversed",
            "Rs 500 debited from a/c XX4821. Amount to automatically be reversed",
            "No refund on Rs 500",
            "Not eligible: not a refund of Rs 500",
            "Refund policy for Rs 500",
            "Refund query on Rs 500",
            "Refund related help, Rs 500",
            "Refund on cancellation of Rs 500",
        )
    }

    @Test
    fun `a refund that is under way, failed or rejected stays a refund`() {
        refunds(
            "Full refund of Rs 500 initiated",
            "No action needed, refund processed",
            "Refund of Rs 500 will be credited within 7 days",
            "Refund within 7 days of Rs 500",
            "100% refund on Rs 500",
            "Full refund on Rs 500",
            "Easy refund, Rs 500",
            "Get a refund of Rs 500",
            "Your refund of Rs 500 has failed",
            "Your refund has been rejected",
            "Full refund failed",
        )
    }

    @Test
    fun `the quoted word is the refund word`() {
        val match = requireNotNull(find("Your refund of Rs 500 is initiated"))
        assertEquals(1 to 1, match.first to match.last)
    }

    @Test
    fun `full, get, easy and 100 percent stop a refund only beside offer wording`() {
        refunds(
            "You will get a refund of Rs 899 in 5-7 days",
            "Order cancelled. You will get your refund of Rs 499 within 5 days",
            "Your full refund of Rs 899 is on its way",
            "We have issued a full refund of Rs 899",
        )
        none(
            "Flat 10% off. 100% refund on failed bookings",
            "Flat 10% off. Full refund of Rs 500 if unused",
            "Flat 10% off. Easy refund on rejected orders, Rs 500",
            "Flat 10% off. Get a refund of Rs 500",
        )
        refunds("Flat 10% off. Full refund of Rs 500 initiated")
    }

    @Test
    fun `no before a number is a label`() {
        refunds(
            "Order No 4821 refund Rs 500",
            "Ref no 88213 refund of Rs 500 to your card",
            "For order no. 7714, refund of Rs 500 is on the way",
            "Complaint no AB refund of Rs 500",
        )
        none("No refund of Rs 500", "Not a refund of Rs 500", "Rs 500, no refund processed")
    }

    @Test
    fun `words after a refund give way to a done word`() {
        refunds(
            "Your refund on cancellation of booking SKY7012 of Rs 540 has been processed",
            "Refund related to order 7714: Rs 500 processed",
        )
        none(
            "Refund policy: Rs 500 processed",
            "Refund query? Rs 500 processed",
            "Refund queries: Rs 500 completed",
            "Refund related to failed orders, Rs 500",
        )
    }

    @Test
    fun `no is a label only beside its number word, in one phrase`() {
        none(
            "Non-refundable booking. No refund after confirmation. Rs 500",
            "For this booking, no refund of Rs 500 applies",
            "Your ticket. No refund of Rs 500",
        )
        refunds("Order No 4821 refund Rs 500", "Ref no 88213 refund of Rs 500 to your card")
    }

    @Test
    fun `a done word before the refund lifts a boast too`() {
        refunds(
            "We have issued a full refund of Rs 899. Get 10% off your next order",
            "We have processed your full refund of Rs 899. Use code SAVE for 10% off",
        )
    }
}
