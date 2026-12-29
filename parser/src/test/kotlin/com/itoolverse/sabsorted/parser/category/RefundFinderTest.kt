// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.money.findMovement
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RefundFinderTest {
    private fun find(body: String): Any? {
        val text = MessageText.of(body)
        return findRefund(text, findMovement(text, SenderKind.BUSINESS_HEADER))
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
}
