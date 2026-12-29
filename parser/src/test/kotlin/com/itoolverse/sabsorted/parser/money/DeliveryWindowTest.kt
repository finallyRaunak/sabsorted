// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.ZONE
import com.itoolverse.sabsorted.parser.sorting.sorter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

/** A window of days is no one day, also when it has already begun (RULE-36). */
class DeliveryWindowTest {
    private val arrival = Instant.parse("2026-12-29T06:30:00Z")

    private fun assertDay(
        expected: String?,
        vararg bodies: String,
    ) {
        val wanted = expected?.let(LocalDate::parse)
        val wrong =
            bodies.indices.filter {
                val result = sorter.sort(IncomingMessage(SERVICE, bodies[it], arrival, ZONE))
                result.dates.delivery?.expectedDate != wanted
            }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `a range or a choice of days shows no date`() =
        assertDay(
            null,
            "Your order will be delivered between 28 Dec and 31 Dec.",
            "Your order will be delivered between 29 Dec and 31 Dec.",
            "Your order will be delivered 28 Dec - 31 Dec.",
            "Your order will be delivered 28 Dec to 31 Dec.",
            "Your order will be delivered on 28 Dec or 31 Dec.",
            "Expected delivery: Mon, 28 Dec - Thu, 31 Dec.",
            "Your parcel arrives 28/12 to 31/12.",
            "आपका ऑर्डर 28 दिसंबर से 31 दिसंबर के बीच डिलीवर होगा।",
            "Aapka order 28 Dec se 31 Dec ke beech deliver hoga.",
            "Aapka parcel 28 Dec ya 31 Dec ko pahunchega.",
        )

    @Test
    fun `one day of delivery is still shown`() =
        assertDay(
            "2026-12-31",
            "Your order will be delivered on 31 Dec.",
            "Your order was shipped on 28 Dec and will be delivered by 31 Dec.",
            "Your order dated 28 Dec will arrive on 31 Dec.",
            "Your order will be delivered on 31 Dec to 14 Park Road.",
            "Your order will be delivered on 31 Dec between 2 pm and 5 pm.",
            "आपका ऑर्डर 31 दिसंबर को डिलीवर होगा।",
        )
}
