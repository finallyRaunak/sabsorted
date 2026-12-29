// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A code that asks to approve a payment moves no money (RULE-27). */
class AskedPaymentTest {
    // Code, amount, direction, stated date and tags.
    private fun read(body: String): String {
        val result = sorted(SERVICE, body)
        val money = result.money
        val date = result.dates.transactionDate.takeIf { result.dates.transactionDateStated }
        val moved = result.tags.filter { it.name == "DEBIT" || it.name == "CREDIT" }
        return "${result.codes.codes.joinToString { it.value }} ${money.amountPaise} " +
            "${money.direction} ${result.dates.transactionDate} $date $moved"
    }

    private fun assertRead(
        expected: String,
        vararg bodies: String,
    ) {
        val wrong = bodies.indices.filter { read(bodies[it]) != expected }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `a payment that a code is to approve has no direction and no date`() =
        assertRead(
            "445566 50000 null null null []",
            "Use OTP 445566 to authorize payment for Rs 500 using card XX3456.",
            "Use OTP 445566 to authorise payment for Rs 500 using card XX3456.",
            "Your OTP is 445566 for transaction of Rs 500 on 29 Dec via card XX3456.",
            "Your OTP is 445566 for Rs 500 using card XX3456.",
            "Enter OTP 445566 to approve Rs 500 spend. Do not use card XX3456 elsewhere.",
            "OTP 445566. Use it to confirm the payment of Rs 500 on 29 Dec from a/c XX3456.",
            "Use OTP 445566 to complete your purchase of Rs 500 on 29 Dec with card XX3456.",
            "445566 is your OTP to approve a Rs 500 debit from a/c XX3456 on 29 Dec.",
            "OTP 445566: Rs 500 ka payment confirm karne ke liye, card XX3456.",
            "कार्ड XX3456 से Rs 500 के भुगतान को पूरा करने के लिए ओटीपी 445566 है।",
            "Card XX3456 se Rs 500 transaction approve karne ke liye OTP 445566 hai.",
        )

    @Test
    fun `a past form in another sentence still counts`() =
        assertRead(
            "445566 50000 DEBIT 2026-11-10 null [DEBIT]",
            "Rs 500 debited from a/c XX3456. Use OTP 445566 to confirm the next payment.",
            "Use OTP 445566 to authorise. Rs 500 spent using card XX3456.",
        )

    @Test
    fun `payments that were made are read as before`() {
        assertRead(
            " 50000 DEBIT 2026-11-10 null [DEBIT]",
            "Rs 500 spent using card XX3456. Never share your OTP.",
            "Rs 500 debited from a/c XX3456. To confirm, call 1800 000 0000.",
            "Payment for Rs 500 using card XX3456 was successful.",
            "Your transaction of Rs 500 using card XX3456 was verified with OTP.",
            "Rs 500 transfer ho gaya from a/c XX3456. Confirm with OTP if asked.",
            "Rs 500 debited from a/c XX3456. Do not share your OTP.",
            "Rs 500 withdrawn using card XX3456 at ATM. Never share your PIN.",
        )
        assertRead(
            "445566 50000 DEBIT 2026-11-10 null [DEBIT]",
            "Rs 500 debited from a/c XX3456 using card. OTP 445566 was used to confirm it.",
        )
    }
}
