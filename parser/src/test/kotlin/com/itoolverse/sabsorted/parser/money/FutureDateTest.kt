// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.sorter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

/** A payment is never dated after today, as the phone or India has it (RULE-36). */
class FutureDateTest {
    // Noon in India on 29 December.
    private val noon = Instant.parse("2026-12-29T06:30:00Z")

    // The stated date, or the assumed one marked with `?`.
    private fun dated(
        body: String,
        zone: String,
        receivedAt: Instant,
    ): String {
        val dates = sorter.sort(IncomingMessage(SERVICE, body, receivedAt, ZoneId.of(zone))).dates
        return "${dates.transactionDate}${if (dates.transactionDateStated) "" else "?"}"
    }

    private fun assertDated(
        expected: String,
        vararg bodies: String,
        zone: String = "Asia/Kolkata",
        receivedAt: Instant = noon,
    ) {
        val wrong = bodies.indices.filter { dated(bodies[it], zone, receivedAt) != expected }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `a day after arrival is not stated`() =
        assertDated(
            "2026-12-29?",
            "Rs 500 debited from A/c XX2112 on 30 Dec.",
            "खाते XX2112 से 30 दिसंबर को Rs 500 डेबिट हुआ।",
            "A/c XX2112 se Rs 500 debit hua on 30/12/26.",
        )

    @Test
    fun `without an account the day after arrival is left out`() =
        assertDated("null?", "Your payment of Rs 500 was received on 30 Dec.")

    @Test
    fun `the day of arrival and earlier days are stated`() {
        assertDated("2026-12-29", "Rs 500 debited from A/c XX2112 on 29 Dec.")
        assertDated("2026-12-28", "Rs 500 debited from A/c XX2112 on 28 Dec.")
        assertDated("2026-12-29", "Your payment of Rs 500 was received on 29 Dec.")
        assertDated(
            "2026-12-29",
            "Rs 500 spent on card XX4821 on 29-12-26.",
            "Rs 500 credited to A/c XX2112 today.",
            "खाते XX2112 में 29 दिसंबर को Rs 500 जमा हुआ।",
        )
        assertDated("2026-12-29?", "Rs 500 debited from A/c XX2112.")
    }

    @Test
    fun `a phone behind India reads India's day as today`() {
        // 1 am on 30 December in India, still 29 December in London.
        val night = Instant.parse("2026-12-29T19:30:00Z")
        val body = "Rs 500 debited from A/c XX2112 on 30 Dec."

        assertDated("2026-12-30", body, zone = "Europe/London", receivedAt = night)
        assertDated("2026-12-29?", "Rs 500 debited from A/c XX2112 on 31 Dec.", zone = "Europe/London")
    }

    @Test
    fun `a phone ahead of India has its own day as today`() {
        // 30 December in Auckland, 29 December in India.
        val body = "Rs 500 debited from A/c XX2112 on 30 Dec."

        assertDated("2026-12-30", body, zone = "Pacific/Auckland", receivedAt = Instant.parse("2026-12-29T12:00:00Z"))
    }
}
