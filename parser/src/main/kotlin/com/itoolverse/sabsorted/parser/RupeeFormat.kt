// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser

import kotlin.math.abs

private const val PAISE = 100L
private const val LAST_GROUP = 3
private const val GROUP = 2

/** `₹1,24,500.75`. Whole rupees show no paise. A negative amount starts with `-`. */
fun formatRupees(paise: Long): String {
    // Each part is small enough to drop its sign, which the whole of Long.MIN_VALUE is not.
    val rupees = abs(paise / PAISE).toString()
    val rest = abs(paise % PAISE)
    val sign = if (paise < 0) "-" else ""
    val fraction = if (rest == 0L) "" else "." + rest.toString().padStart(2, '0')
    return "$sign₹${grouped(rupees)}$fraction"
}

// The last three digits, then pairs.
private fun grouped(digits: String): String {
    if (digits.length <= LAST_GROUP) return digits
    val head = digits.dropLast(LAST_GROUP)
    val pairs =
        head
            .reversed()
            .chunked(GROUP)
            .joinToString(",")
            .reversed()
    return pairs + "," + digits.takeLast(LAST_GROUP)
}
