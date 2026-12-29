// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReferenceNumberTest {
    private fun check(
        expected: Boolean,
        vararg bodies: String,
    ) = bodies.forEachIndexed { case, body ->
        if (expected) {
            assertTrue(hasReference(MessageText.of(body)), "case $case")
        } else {
            assertFalse(hasReference(MessageText.of(body)), "case $case")
        }
    }

    @Test
    fun `a reference follows its word`() {
        check(
            true,
            "order 4821",
            "booking SKY7012",
            "tracking AB123",
            "awb 123456",
            "PNR DX40817",
            "ऑर्डर 418206",
            "Order id 4821",
            "order no. 4821",
            "order number: 4821",
            "order #4821",
            "PNR:4821",
            "Order 405-1234567",
            "tracking PP-881204",
            "booking id no 4821",
        )
    }

    @Test
    fun `other numbers are no reference`() {
        check(
            false,
            "order 482",
            "order AB12",
            "order of 4821",
            "order Rs 4821",
            "Thanks for your order. 4821 points",
            "ticket 4821",
            "your order",
            "order, 4821 left",
            "order 4-5",
        )
    }
}
