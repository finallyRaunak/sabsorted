// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.Tag
import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** A bill that says nothing is owed has no due tag and no due date (RULE-28). */
class NegatedDueTest {
    private fun assertDue(
        expected: Pair<Boolean, LocalDate?>,
        vararg bodies: String,
    ) {
        val wrong =
            bodies.indices.filter {
                val result = sorted(SERVICE, bodies[it])
                ((Tag.DUE in result.tags) to result.dates.dueDate) != expected
            }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `a denied due word asks for nothing`() =
        assertDue(
            false to null,
            "Your credit card bill has been paid. No payment is due as of 29 Dec.",
            "Credit card statement: nothing is due on 5 Jan.",
            "Your card bill: no amount is due on 5 Jan.",
            "Your EMI account: no dues are pending as of 5 Jan.",
            "There is no outstanding amount on your card as of 29 Dec.",
            "Electricity bill: no payment due till 5 Jan.",
            "बिजली बिल: 5 जनवरी तक कोई भुगतान देय नहीं है।",
            "आपके कार्ड बिल पर कोई बकाया राशि नहीं है। 5 जनवरी",
            "Aapke card bill par koi payment due nahi hai, 5 Jan tak.",
            "Card bill: kuch bhi due nahi h. 29 Dec",
            "Aapke loan par koi bakaya amount nahi hai 5 Jan",
        )

    @Test
    fun `a new due date in another clause stays`() =
        assertDue(
            true to LocalDate.parse("2027-01-05"),
            "Your card bill is paid. No payment is due now. Next due date is 5 Jan.",
            "No late fee, your card bill of Rs 500 is due on 5 Jan.",
            "No change in plan, your card bill amount due by 5 Jan is Rs 500.",
            "Your card bill of Rs 500 is due on 5 Jan. Ignore if no dues.",
            "No cost EMI of Rs 500 due on 5 Jan.",
            "Card bill Rs 500 due, nahi bharne par late fee. 5 Jan",
            "Card bill Rs 500 due on 5 Jan, no extra charge.",
            "कार्ड बिल: बकाया राशि नहीं भरने पर शुल्क लगेगा। अंतिम तारीख 5 जनवरी Rs 500",
            "Loan no 4821 EMI Rs 500 due on 5 Jan.",
            "Account no amount due Rs 500 on 5 Jan for your card bill.",
        )
}
