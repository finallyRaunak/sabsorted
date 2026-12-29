// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RupeeFormatTest {
    @Test
    fun `rupees are grouped the Indian way and paise show only when there are some`() {
        assertEquals("₹0", formatRupees(0))
        assertEquals("₹0.05", formatRupees(5))
        assertEquals("₹999", formatRupees(99900))
        assertEquals("₹1,000", formatRupees(100000))
        assertEquals("₹1,00,000", formatRupees(10000000))
        assertEquals("₹1,24,500.75", formatRupees(12450075))
    }

    @Test
    fun `a negative amount starts with a minus sign`() {
        assertEquals("-₹500", formatRupees(-50000))
        assertEquals("-₹0.05", formatRupees(-5))
        assertEquals("-₹9,22,33,72,03,68,54,775.80", formatRupees(-922337203685477580))
    }

    @Test
    fun `the largest amounts of either sign are written whole`() {
        assertEquals("₹92,23,37,20,36,85,47,758.07", formatRupees(Long.MAX_VALUE))
        assertEquals("-₹92,23,37,20,36,85,47,758.08", formatRupees(Long.MIN_VALUE))
    }
}
