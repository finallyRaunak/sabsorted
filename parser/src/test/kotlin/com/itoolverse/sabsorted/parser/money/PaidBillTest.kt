// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.datesIn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** A bill that is paid, or that asks for nothing, is not due. */
class PaidBillTest {
    private fun billed(body: String): Boolean {
        val text = MessageText.of(body)
        val bill = findBill(text, SenderKind.BUSINESS_HEADER, datesIn(text, LocalDate.of(2026, 12, 29)))
        return bill != null && !bill.asksNothing
    }

    private fun wrong(
        expected: Boolean,
        vararg bodies: String,
    ) = assertEquals(emptyList<Int>(), bodies.indices.filter { billed(bodies[it]) != expected }, "wrong cases")

    @Test
    fun `an empty or paid bill is no bill`() =
        wrong(
            false,
            "Payment of Rs 640 received for your bill. Amount due: Rs 0",
            "We received Rs 640 against your bill due on 5 Jan. Thank you.",
            "Your bill payment of Rs 640 is successful. Bill due date was 5 Jan.",
            "Your bill due on 5 Jan is cleared.",
            "No payment due on your card XX9012. Statement amount Rs 0.",
            "Your bill for December is Rs 0. Due date 5 Jan.",
            "Thank you for paying Rs 640 towards your bill due on 5 Jan.",
            "Your bill amount Rs 640 has been paid. Amount due: Rs 0",
            "Rs 640 debited for your electricity bill. Outstanding: Rs 0. Due date 5 Jan",
            "आपका बिल ₹640 प्राप्त हुआ। बकाया ₹0",
        )

    @Test
    fun `a bill that still asks for money stays`() =
        wrong(
            true,
            "We have received premium of Rs 5,000 for your policy. Next due date 20-Jan-2028",
            "Payment of Rs 200 received. Your bill of Rs 700 is due on 5 Jan.",
            "Payment of Rs 200 received, Rs 500 of your bill is still due on 5 Jan.",
            "Payment received for your gas bill. Your power bill of Rs 700 is due on 5 Jan.",
            "Your bill of Rs 700 is due on 5 Jan. Payment not yet received.",
            "Your bill of Rs 700 is due on 5 Jan. Ignore if payment is received.",
            "Electricity bill of Rs 700 received. Due date 5 Jan.",
            "Your bill of Rs 700 is due on 5 Jan and must be cleared.",
            "Minimum due Rs 0, total due Rs 500 on your card bill by 5 Jan.",
        )

    @Test
    fun `nothing left from before does not empty a bill`() {
        val cases =
            listOf(
                "Electricity bill for Dec: Rs 1,240. Arrears: Rs 0. Due date: 5 Jan",
                "Water bill Rs 640 generated. Outstanding: Rs 0. Due by 5 Jan",
                "Bill amount Rs 1,240\nLate fee due Rs 0\nDue date 5 Jan",
                "School fee of Rs 5,000 for Jan. Previous due Rs 0. Last date 5 Jan",
                "बिजली बिल ₹1,240। पिछला बकाया ₹0। अंतिम तिथि 5 जनवरी",
                "Amount Rs 1,240. Previous dues Rs 0. Pay by 5 Jan for your recharge",
                "Electricity bill Rs 1,240, ignore if already paid. Arrears: Rs 0. Due date: 5 Jan",
            )
        wrong(true, *cases.toTypedArray())
    }
}
