// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PayeeReaderTest {
    private fun names(vararg cases: Pair<String, String>) =
        cases.forEachIndexed { case, (body, payee) -> assertEquals(payee, money(body).payee, "case $case") }

    private fun unknown(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertNull(money(body).payee, "case $case") }

    @Test
    fun `a debit names the payee after to, at or towards`() {
        names(
            "Rs 500 debited from a/c XX4821 to Ramesh Traders on 18-11-26" to "Ramesh Traders",
            "Rs 500 spent on card XX4821 at CineNook. Avl limit Rs 900" to "CineNook",
            "Rs 500 debited from a/c XX4821 towards Gupta Kirana. Bal Rs 900" to "Gupta Kirana",
            "Rs 500 sent from a/c XX4821 to chai.stall@demobank on 05-11-26" to "chai.stall@demobank",
            "Rs 500 paid from a/c XX4821 to M.G. Road Fuels by UPI" to "M.G. Road Fuels",
            "Your transfer of Rs 500 to Farida went through from a/c XX4821" to "Farida",
            "Rs 500 debited from a/c XX4821; to VPA ravi@demobank; ref 5" to "ravi@demobank",
            "Rs 500 debited from a/c XX4821 to Ramesh – Ref 5" to "Ramesh",
        )
    }

    @Test
    fun `a credit names the payer after from`() {
        names("Rs 500 credited to a/c XX4821 from Nila Travels. Bal Rs 900" to "Nila Travels")
    }

    @Test
    fun `Hindi and Hinglish name the other side just before the particle`() {
        names(
            "khaate XX3304 se Rs 850 kat gaye, Gupta Kirana ko, 06-11-26" to "Gupta Kirana",
            "Pebble: Rs 500 a/c 9902 se debit hua, payment Harit Nursery ko gaya" to "Harit Nursery",
            "आपके खाते XX5043 से ₹750 कटे, शर्मा मेडिकल को भुगतान" to "शर्मा मेडिकल",
            "Priya se Rs 2,000 aapke a/c XX8899 me credit hua" to "Priya",
        )
    }

    @Test
    fun `a payment that is only asked for names its payee directly after the amount`() {
        names("Payment request of Rs 500 to Harit Nursery from a/c XX4821" to "Harit Nursery")
    }

    @Test
    fun `text that is not a name is unknown`() {
        unknown(
            "Rs 500 spent on card XX4821 at . YOUR AVAILABLE LIMIT IS Rs 900",
            "Rs 500 spent on card XX4821 at Your available limit is Rs 900",
            "Rs 500 debited from a/c XX4821 to 9876543210",
            "Rs 500 debited from a/c XX4821 to 50999",
            "Rs 500 debited from a/c XX4821 to http://shop.example",
            "Rs 500 debited from a/c XX4821 to shop.example",
            "Rs 500 debited from a/c XX4821 to Ramesh Rs 20",
            "Rs 500 debited from a/c XX4821 to Ramesh account",
            "Rs 500 debited from a/c XX4821 to Demo Bank",
            "Rs 500 debited from a/c XX4821 to HDFC",
            "Rs 500 debited from a/c XX4821 to a/c XX9999",
            "Rs 500 debited from a/c XX4821 to Sri Venkateswara Provision And General Stores",
            "Rs 500 debited from a/c XX4821 to AVOID CHARGES",
            "Rs 500 debited from a/c XX4821 to Gupta kirana shop",
            "Rs 500 debited from a/c XX4821 to Ramesh at Big Mall",
            "Rs 500 withdrawn from a/c XX4821 at ATM QB0442",
            "Rs 500 credited to a/c XX4821, NEFT se",
            "Rs 500 paid from a/c XX4821 to Merchant",
            "Rs 500 paid from a/c XX4821 at POS",
        )
    }

    @Test
    fun `a name past the longest is never cut down to fit`() {
        val forty = "Ramesh Kumar Verma Singh Chauhan Rathore"
        unknown(
            "Rs 500 debited from a/c XX4821 to $forty Yadav",
            "a/c XX4821 se Rs 500 kat gaye, Yadav $forty ko",
            "Rs 500 debited from a/c XX4821 to ANY BRANCH",
            "आपके खाते XX6001 से ₹150 कटे, बिजली बिल भरने को",
        )
        names("Rs 500 debited from a/c XX4821 to $forty" to forty)
    }

    @Test
    fun `no payee is read from a bill, an offer or a balance`() {
        unknown(
            "Your plan expires on 28-11-26. Recharge with Rs 299 to Stay Active",
            "Rs 120 off today. To Stop reply STOP",
            "Balance in a/c XX4821 at Demo Branch is Rs 500",
        )
    }
}
