// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Ordinary wordings that were read wrongly at some time, each with what must be read now.
// The messages are made up. Dates are for a message that arrives on 12 December 2026.

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.fixtures.phoneSender

private const val DEBIT = "Rs 500 debited from a/c XX4821"
private const val CREDIT = "Rs 500 credited to a/c XX4821"
private const val CARD = "Rs 500 spent on card XX4821"
private const val FORTY = "Ramesh Kumar Verma Singh Chauhan Rathore"

/** A message and the value to read from it; null when there is none. */
internal class Wording(
    val body: String,
    val value: String?,
)

private fun each(
    value: String?,
    vararg bodies: String,
) = bodies.map { Wording(it, value) }

private fun to(vararg names: String) = names.map { Wording("$DEBIT to $it", it) }

internal val PAYEE_UNKNOWN: List<Wording> =
    each(
        null,
        "$DEBIT to $FORTY Yadav",
        "a/c XX4821 se Rs 500 kat gaye, Yadav $FORTY ko",
        "$DEBIT to ANY BRANCH",
        "आपके खाते XX6001 से ₹150 कटे, बिजली बिल भरने को",
        "आपके खाते XX6001 से ₹150 कटे, नया शर्मा मेडिकल को",
        "$DEBIT at IST",
        "$DEBIT at Time",
        "$DEBIT at Time 14:05:09",
        "$DEBIT at 14:05 IST",
        "$DEBIT to Rs.",
        "$DEBIT to INR",
        "आपके अनुरोध पर आपके कार्ड XX7712 से रु 500 डेबिट किए गए",
        "कार्ड XX8876 से ₹999 का खर्च ऑनलाइन तौर पर",
        "कार्ड XX8876 से ₹999 का खर्च स्टोर काउंटर पर",
        "कार्ड XX8876 से ₹999 का खर्च ऑनलाइन पर",
        "कार्ड XX8876 से ₹999 का खर्च किस्तों पर",
        "कार्ड XX8876 से ₹999 का खर्च क्रेडिट सीमा पर",
        "$CARD. Extra Reward par",
        "$CARD, No Cost EMI par",
        "$CARD, Rs 500 No Cost EMI par",
        "$CARD, Demo MunchMitra par",
        "Rs 500 spent on card par",
        "$CARD, Demo link par",
        "$CARD, Demo number par",
        "$CARD, Demo time par",
        "a/c XX4821 se Rs 500 kat gaye, MunchMitra par",
        "$DEBIT\nFrom Nila Travels",
        "$CREDIT\nFrom Demo Bank",
        "$DEBIT\nTo Block UPI call 1800",
        "Your statement is ready\nTo Ramesh Kumar",
        "$DEBIT\nTo Raise Dispute call us",
        "$DEBIT\nTo Deactivate UPI call us",
        "$DEBIT\nTo Unblock, call us",
        "$DEBIT\nTo Lodge Complaint call",
        "$DEBIT\nTo Know More visit the app",
        "$DEBIT\nTo Stop Alerts SMS STOP",
        "$DEBIT\nAt Demo Portal click here",
    )

internal val PAYEE_NAMED: List<Wording> =
    to(
        "M & M Stores",
        "Johnson & Sons",
        "Gupta & Sons",
        "The Current Affairs",
        "Hotel Clear Water",
        "Sharma Mob Shop",
        "Raj Info Solutions",
    ) +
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
            "Available Rs 9",
            "Avail. Bal Rs 5",
            "Clr. Bal",
            "Total Avl Bal",
            "Total Avbl Bal",
            "Mob 45",
            "Info 45",
            "Mob ${phoneSender(n = 23).takeLast(10)}",
            "Mobile ${phoneSender(n = 23).takeLast(10)}",
            "Ph ${phoneSender(n = 23).takeLast(10)}",
            "Mob No ${phoneSender(n = 23).takeLast(10)}",
            "Available Credit Limit Rs 5",
            "Mob Bkg",
            "Mobile Banking",
        ).map { Wording("$DEBIT to Ramesh $it", "Ramesh") } +
        listOf("और", "सफलतापूर्वक", "सुबह", "शाम", "अभी", "द्वारा", "आज", "कल", "कुल")
            .map { Wording("आपके खाते XX6001 से ₹150 कटे, $it शर्मा मेडिकल को", "शर्मा मेडिकल") } +
        each(
            "$FORTY",
            "$DEBIT to $FORTY",
        ) +
        each(
            "Kumar Motors Pvt. Ltd",
            "$DEBIT to Kumar Motors Pvt. Ltd. Bal Rs 900",
            "$DEBIT to Kumar Motors Pvt. Ltd.",
        ) +
        each(
            "Sharma & Co",
            "$DEBIT to Sharma & Co. on 05-12-26",
        ) +
        each(
            "Gupta & Sons",
            "a/c XX4821 se Rs 500 kat gaye, Gupta & Sons ko",
        ) +
        each(
            "शर्मा",
            "आपके खाते XX6001 से ₹150 कटे शर्मा को",
        ) +
        each(
            "Ramesh",
            "a/c XX4821 se Rs 500 kat gaye zyada jaankari Ramesh ko",
        ) +
        each(
            "RAMESH KUMAR",
            "Sent Rs.500\nFrom Demo Bank A/C *4821\nTo RAMESH KUMAR\nOn 05/12/26",
            "$DEBIT\nTo RAMESH KUMAR On 09/12/26",
            "$DEBIT\nTo RAMESH KUMAR Ref 6345",
            "$DEBIT\nTo RAMESH KUMAR, UPI Ref 6345",
        ) +
        each(
            "CineNook",
            "$CARD\nAt CineNook\nOn 05/12/26",
        ) +
        each(
            "Nila Travels",
            "$CREDIT\nFrom Nila Travels\nBal Rs 900",
        ) +
        each(
            "rohit@demobank",
            "$CREDIT\nFrom VPA rohit@demobank (UPI 634500002)",
        ) +
        each(
            "ramesh@demobank",
            "$DEBIT\nTo VPA ramesh@demobank (UPI Ref No 6345)",
        ) +
        each(
            "DEMO MART",
            "$CARD\nAt DEMO MART on 09-12-26.",
            "$CARD\nAt DEMO MART. Not you?",
            "$CARD\nAt DEMO MART Avl Lmt Rs 5",
        ) +
        each(
            "DEMO MART",
            "$CARD\nAt DEMO MART. Not you? Call 18001234",
        ) +
        each(
            "MunchMitra",
            "card XX2207 se Rs 1,899 ka kharcha MunchMitra par hua",
            "$CARD, Rs 500 MunchMitra par",
            "card XX4821 se Rs 500 ka kharch MunchMitra par",
        ) +
        each(
            "थ्रेडलूम",
            "कार्ड XX8876 से ₹999 का खर्च थ्रेडलूम पर",
        )
