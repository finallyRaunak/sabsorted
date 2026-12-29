// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Ordinary wordings whose dates or limit were read wrongly at some time. The messages are made up,
// and arrive on 12 December 2026.

package com.itoolverse.sabsorted.parser.money

private const val DEBIT = "Rs 500 debited from a/c XX4821"

private fun each(
    value: String?,
    vararg bodies: String,
) = bodies.map { Wording(it, value) }

internal val TRANSACTION_DATES: List<Wording> =
    each(
        "2026-12-05",
        "Sent Rs.500\nFrom Demo Bank A/C *4821\nTo RAMESH KUMAR\nOn 05/12/26",
        "$DEBIT\n05-12-26\nBal Rs 900",
    ) +
        each(
            "2026-11-16",
            "$DEBIT on 16-11-26. Bill date 01-11-26",
        ) +
        each(
            "2026-12-01",
            "$DEBIT\nOn 01-12-26 14:05",
            "$DEBIT\nOn 01-12-26 at 14:05:22",
            "$DEBIT\nOn 01-12-26.",
            "$DEBIT\n01-12-26 14:05 hrs",
        ) +
        each(
            "2026-12-08",
            "$DEBIT\nOn 08-12-26 Ref 12345",
            "$DEBIT\nOn 08-12-26. Not You?",
            "$DEBIT\nOn 08-12-26 by UPI",
            "$DEBIT\nOn 08-12-26 via app",
            "$DEBIT\nOn 08-12-26 UPI:6345",
            "$DEBIT\nOn 08-12-26 (ref 5)",
            "$DEBIT\nOn 08-12-26 14:22:10 (IST)",
            "$DEBIT\nOn 2026-12-08:14:22:10",
            "Rs 799 debited from a/c XX4821 for Airtel bill via AutoPay on 08-12-26",
        ) +
        each(
            null,
            "$DEBIT\nOn 01-11-26, we revised charges.",
        ) +
        each(
            "2026-12-08",
            "Paid Rs 2,000 to your credit card XX4821 on 08-12-26. Next due date 05-01-27",
            "Your EMI of Rs 2,000 debited from a/c XX4821 on 08-12-26. Next EMI due date is 05-01-27",
        )

internal val DUE_DATES: List<Wording> =
    each(
        "2027-01-05",
        "Paid Rs 2,000 to your credit card XX4821 on 08-12-26. Next due date 05-01-27",
        "Your EMI of Rs 2,000 debited from a/c XX4821 on 08-12-26. Next EMI due date is 05-01-27",
        "Bill payment of Rs 799 successful on 08-12-26. Next due date is 05-01-27",
        "Recharge of Rs 299 successful on 08-12-26. Plan expires on 05-01-27",
        "Bill payment of Rs 799 successful on 08-12-26, next due date 05-01-27",
        "Payment of Rs 500 successful towards your credit card outstanding on 08-12-26. Next due date 05-01-27",
    ) +
        each(
            "2027-01-07",
            "Bill of Rs 799 paid by autopay on 08-12-26. Next due date 07-01-27",
        ) +
        each(
            null,
            "Paid Rs 799 on 08-12-26. Next bill due soon.",
            "Rs 799 debited from a/c XX4821 for Airtel bill via AutoPay on 08-12-26",
            "Rs 5,000 paid towards your card outstanding on 08-12-26.",
            "You paid Rs 799 for your overdue bill on 08-12-26",
            "We have received your payment of Rs 500 for your bill on 04-12-26. Next bill due soon",
            "Payment of Rs 1,450 has been received on your card XX4821 on 04-12-26. Total due Rs 0",
            "Aapka Rs 500 ka payment mila on 04-12-26. Agla bill due",
            "आपका बिल भुगतान 04-12-26 को प्राप्त हुआ। Next bill due soon",
            "आपका Rs 500 का भुगतान 04-12-26 को मिला। अगला बिल due",
            "You paid Rs 899 towards your due bill on 03-12-26",
            "We have received payment of Rs 1,450 towards your total amount due on 04-12-26.",
        ) +
        each(
            "2026-12-10",
            "We have received your order. Your bill of Rs 500 is due on 10-12-26",
        ) +
        each(
            "2026-12-25",
            "Your EMI of Rs 500 will be debited on 25-12-26",
            "Card bill of Rs 500, statement 01-12-26, due 25-12-26",
            "Card bill 01-12-26 due 25-12-26 Rs 500",
        ) +
        each(
            "2026-12-15",
            "Your post paid bill of Rs 500 is due on 15-12-26",
            "Pay your paid subscription bill of Rs 500 due on 15-12-26",
        )

internal val DELIVERY_DATES: List<Wording> =
    each(
        null,
        "Your order dated 05-12-26 has been delivered",
        "Your order of 05-12-26 has been delivered",
        "Order placed on 05-12-26 is delivered",
        "Order you ordered on 05-12-26 is delivered",
        "LPG cylinder against booking dated 05-12-26 is delivered",
        "ऑर्डर 5 दिसंबर को बुक हुआ था, डिलीवर हो गया",
        "Cylinder booked on 12-12-26 will be delivered",
        "Cylinder booking on 12-12-26 will be delivered",
        "Delivery for your booking of 12-12-26",
        "Delivery of your parcel of 12-12-26",
        "Order placed 05 Dec has been delivered",
        "Your delivery has been rescheduled from 12 Dec to 14 Dec",
        "Your order will be delivered between 12 Dec and 15 Dec",
        "Your order will be delivered on 12 Dec or 13 Dec",
        "Delivery date changed from 12 Dec to 14 Dec",
        "Expected delivery: 12 Dec - 15 Dec",
        "Your parcel will arrive between 12-12-26 and 15-12-26",
        "Your order ordered 05 Dec is delivered",
        "Your order placed on Mon, 05 Dec has been delivered",
    ) +
        each(
            "2026-12-12",
            "Your booking will be delivered on 12 Dec",
            "Your booking ID 123 will be delivered on 12 Dec",
            "Booking #9 delivery expected on 12 Dec",
            "Your cylinder booking is confirmed and will be delivered on 12 Dec",
            "Expected delivery date of 12 Dec",
            "Your parcel will be delivered on the morning of 12 Dec",
            "आपकी बुकिंग 12 दिसंबर को डिलीवर होगी",
        ) +
        each(
            "2026-12-14",
            "Your order placed today will be delivered by 14 Dec",
            "Your order was placed and will be delivered by 14 Dec",
        ) +
        each(
            "2026-12-13",
            "Your order placed today will arrive tomorrow",
        )

internal val LIMITS: List<Wording> =
    each(
        "900",
        "Rs 500 spent on card XX4821. Available credit limit Rs 900",
        "Rs 500 spent on card XX4821. Limit available: Rs 900",
        "Rs 500 spent on card XX4821. Available limit on card XX4821 is Rs 900",
    )
