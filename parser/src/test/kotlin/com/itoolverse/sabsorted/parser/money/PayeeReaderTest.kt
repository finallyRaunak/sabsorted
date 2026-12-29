// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val DEBIT = "Rs 500 debited from a/c XX4821"

class PayeeReaderTest {
    private fun names(vararg cases: Pair<String, String>) =
        cases.forEachIndexed { case, (body, payee) -> assertTrue(money(body).payee == payee, "case $case") }

    private fun unknown(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertTrue(money(body).payee == null, "case $case") }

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
    fun `an ampersand joins the two parts of a name`() {
        names(
            "$DEBIT to M & M Stores on 05-12-26" to "M & M Stores",
            "$DEBIT to Johnson & Sons. Bal Rs 900" to "Johnson & Sons",
            "$DEBIT to Gupta & Sons" to "Gupta & Sons",
            "a/c XX4821 se Rs 500 kat gaye, Gupta & Sons ko" to "Gupta & Sons",
        )
    }

    @Test
    fun `a name ends before a reference, a number or a balance`() {
        val after =
            listOf(
                "Txn No 4555",
                "transaction 45",
                "Reference 45",
                "Ref.No.45",
                "UTR 45",
                "RRN 45",
                "Id 45",
                "No. 45",
                "4555",
                "XX9999",
                "Avbl Bal Rs 9",
                "Avail Bal Rs 9",
                "Avl Rs 9",
                "Clr Bal Rs 9",
                "Clear Bal",
                "Clr Limit",
                "Info: 45",
                "Current Bal",
                "Total Bal",
                "Updated Bal",
                "Bal Rs 9",
                "Balance Rs 9",
                "Check app",
                "Download app",
                "Not you?",
                "If not you",
                "Call us",
                "SMS BLOCK",
            )
        names(*after.map { "$DEBIT to Ramesh $it" to "Ramesh" }.toTypedArray())
    }

    @Test
    fun `a word that only labels a balance may be part of a name`() =
        names(
            *listOf("The Current Affairs", "Hotel Clear Water", "Sharma Mob Shop", "Raj Info Solutions")
                .map { "$DEBIT to $it" to it }
                .toTypedArray(),
            "$DEBIT to Ramesh Avbl Bal" to "Ramesh",
        )

    @Test
    fun `a label followed by a number leaves no name`() =
        unknown("$DEBIT to Ramesh Mob 45", "$DEBIT to Ramesh Info 45", "$DEBIT to Ramesh Available Rs 9")

    @Test
    fun `before par a name counts only directly after an amount or a word for spending`() {
        names(
            "Rs 500 spent on card XX4821, Rs 500 MunchMitra par" to "MunchMitra",
            "card XX4821 se Rs 500 ka kharch MunchMitra par" to "MunchMitra",
        )
        unknown(
            "आपके अनुरोध पर आपके कार्ड XX7712 से रु 500 डेबिट किए गए",
            "कार्ड XX8876 से ₹999 का खर्च ऑनलाइन तौर पर",
            "कार्ड XX8876 से ₹999 का खर्च स्टोर काउंटर पर",
            "कार्ड XX8876 से ₹999 का खर्च ऑनलाइन पर",
            "कार्ड XX8876 से ₹999 का खर्च किस्तों पर",
            "कार्ड XX8876 से ₹999 का खर्च क्रेडिट सीमा पर",
            "Rs 500 spent on card XX4821. Extra Reward par",
            "Rs 500 spent on card XX4821, No Cost EMI par",
            "Rs 500 spent on card XX4821, Rs 500 No Cost EMI par",
            "Rs 500 spent on card XX4821, Demo MunchMitra par",
        )
    }

    @Test
    fun `a line that begins with To gives a name only when the name ends the line`() =
        unknown(
            "Rs 500 debited from a/c XX4821\nTo Raise Dispute call us",
            "Rs 500 debited from a/c XX4821\nTo Deactivate UPI call us",
            "Rs 500 debited from a/c XX4821\nTo Unblock, call us",
            "Rs 500 debited from a/c XX4821\nTo Lodge Complaint call",
        )

    @Test
    fun `short company forms keep a name going`() =
        names(
            "$DEBIT to Kumar Motors Pvt. Ltd. Bal Rs 900" to "Kumar Motors Pvt. Ltd",
            "$DEBIT to Kumar Motors Pvt. Ltd." to "Kumar Motors Pvt. Ltd",
            "$DEBIT to Sharma & Co. on 05-12-26" to "Sharma & Co",
        )

    @Test
    fun `a time zone, a clock or a currency marker is no name`() =
        unknown(
            "$DEBIT at IST",
            "$DEBIT at Time",
            "$DEBIT at Time 14:05:09",
            "$DEBIT at 14:05 IST",
            "$DEBIT to Rs.",
            "$DEBIT to INR",
        )

    @Test
    fun `walking back in Hindi stops at words that are no part of a name`() {
        val stops =
            listOf("और", "सफलतापूर्वक", "सुबह", "शाम", "अभी", "द्वारा", "आज", "कल", "कुल")
        names(*stops.map { "आपके खाते XX6001 से ₹150 कटे, $it शर्मा मेडिकल को" to "शर्मा मेडिकल" }.toTypedArray())
        names("आपके खाते XX6001 से ₹150 कटे शर्मा को" to "शर्मा")
        names("a/c XX4821 se Rs 500 kat gaye zyada jaankari Ramesh ko" to "Ramesh")
        unknown("आपके खाते XX6001 से ₹150 कटे, नया शर्मा मेडिकल को")
    }

    @Test
    fun `a line that begins with To, At or From names the other side`() {
        names(
            "Sent Rs.500\nFrom Demo Bank A/C *4821\nTo RAMESH KUMAR\nOn 05/12/26" to "RAMESH KUMAR",
            "Rs 500 spent on card XX4821\nAt CineNook\nOn 05/12/26" to "CineNook",
            "Rs 500 credited to a/c XX4821\nFrom Nila Travels\nBal Rs 900" to "Nila Travels",
        )
        unknown(
            "Rs 500 debited from a/c XX4821\nFrom Nila Travels",
            "Rs 500 credited to a/c XX4821\nFrom Demo Bank",
            "Rs 500 debited from a/c XX4821\nTo Block UPI call 1800",
            "Your statement is ready\nTo Ramesh Kumar",
        )
    }

    @Test
    fun `a card spend names the payee directly before par`() {
        names(
            "card XX2207 se Rs 1,899 ka kharcha MunchMitra par hua" to "MunchMitra",
            "कार्ड XX8876 से ₹999 का खर्च थ्रेडलूम पर" to "थ्रेडलूम",
        )
        unknown(
            "Rs 500 spent on card par",
            "Rs 500 spent, card XX4821, Demo link par",
            "Rs 500 spent, card XX4821, Demo number par",
            "Rs 500 spent, card XX4821, Demo time par",
            "a/c XX4821 se Rs 500 kat gaye, MunchMitra par",
        )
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
