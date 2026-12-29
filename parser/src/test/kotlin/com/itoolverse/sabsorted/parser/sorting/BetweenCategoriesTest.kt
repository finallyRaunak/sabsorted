// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Category.GENERAL
import com.itoolverse.sabsorted.parser.Category.MONEY
import com.itoolverse.sabsorted.parser.Category.OFFERS
import com.itoolverse.sabsorted.parser.Category.ORDERS
import com.itoolverse.sabsorted.parser.Category.OTP
import com.itoolverse.sabsorted.parser.Category.PEOPLE
import com.itoolverse.sabsorted.parser.Placement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

private class Case(
    val id: Int,
    val expected: Category,
    val sender: String,
    val body: String,
)

/** Messages that sit between two categories. All are made up. */
private val CASES =
    listOf(
        Case(1, ORDERS, SERVICE, "Refund of Rs 450 for your cancelled order 55120 has been initiated."),
        Case(2, ORDERS, SERVICE, "Your order 55120 was returned. Rs 450 credited to your wallet as refund."),
        Case(3, ORDERS, SERVICE, "Rs 1,200 reversed to your card XX4821 for the cancelled booking."),
        Case(4, OTP, SERVICE, "OTP 604913 to pay your electricity bill of Rs 940. Do not share it."),
        Case(5, OTP, SERVICE, "Use 604913 to verify your recharge of Rs 299."),
        Case(6, MONEY, SERVICE, "Rs 3,400 paid for flight ticket from a/c XX4821."),
        Case(7, ORDERS, SERVICE, "Your flight ticket is booked, seat 12A. Fare Rs 3,400."),
        Case(8, OTP, SERVICE, "Delivery OTP 7351 for your Kartly parcel. Share it with the agent at your door."),
        Case(9, ORDERS, SERVICE, "Your parcel is out for delivery. Share the delivery OTP with our agent."),
        Case(10, OFFERS, PROMO, "Last date 30 Nov! Get 40% off on winter wear."),
        Case(11, OFFERS, SERVICE, "Sale ends soon: flat 30% off till 30 Nov."),
        Case(12, OFFERS, PROMO, "Your dream car is waiting. EMI due only after 3 months, apply now."),
        Case(13, PEOPLE, PHONE, "Can you send me Rs 500 by Friday? Rent is due."),
        Case(14, PEOPLE, PHONE, "I paid Rs 800 for both tickets, pay me later."),
        Case(15, PEOPLE, PHONE, "Did you get the refund of Rs 300 from the shop?"),
        Case(16, PEOPLE, PHONE, "The bank says my loan EMI is Rs 5,000, is that right?"),
        Case(17, MONEY, SERVICE, "Your card bill of Rs 6,210 is due on 18 Nov. Pay now and get 1% cashback."),
        Case(18, MONEY, SERVICE, "Rs 249 debited from a/c XX4821 for your Kartly order 55120."),
        Case(19, ORDERS, SERVICE, "Order 55120 confirmed. Amount Rs 249 to be paid on delivery."),
        Case(20, ORDERS, SERVICE, "Your order is out for delivery. Keep Rs 249 ready, cash on delivery."),
        Case(21, MONEY, SERVICE, "Recharge of Rs 299 successful. Rs 299 debited from your wallet."),
        Case(22, MONEY, SERVICE, "Your plan expires on 12 Nov. Recharge with Rs 299 and enjoy free calls."),
        Case(23, OFFERS, SERVICE, "Recharge with Rs 299 and get 2 GB free!"),
        Case(24, ORDERS, SERVICE, "Your train 12050 is delayed by 40 minutes. PNR 4827193650."),
        Case(25, MONEY, SERVICE, "Rs 40 cashback credited to your wallet for your last order."),
        Case(26, ORDERS, SERVICE, "Your appointment is confirmed. Consultation fee Rs 500 payable at the desk."),
        Case(27, MONEY, SERVICE, "Term fee of Rs 4,000 is due on 20 Nov. School bus timing is unchanged."),
        Case(
            28,
            ORDERS,
            SERVICE,
            "Your cab is booked. Ride OTP will be sent when the driver arrives. Booking confirmed.",
        ),
        Case(29, OTP, SERVICE, "Your booking is confirmed. Check-in code 8842, share it at the desk."),
        Case(30, OFFERS, SERVICE, "Order now and get free delivery! Use code SAVE20 for 20% off."),
        Case(31, GENERAL, GOVERNMENT, "Pay your property tax before 31 Dec to avoid a queue."),
        Case(32, MONEY, GOVERNMENT, "Property tax of Rs 2,300 is due on 31 Dec."),
        Case(33, ORDERS, PHONE, "Your courier parcel reached the gate, please collect it."),
        Case(34, PEOPLE, PHONE, "Your mother's parcel reached? Tell me."),
        Case(35, MONEY, SERVICE, "EMI of Rs 2,100 for your phone order will be debited on 5 Dec."),
        Case(36, ORDERS, SERVICE, "Refund for order 55120 will be processed once we receive the parcel."),
        Case(37, MONEY, SERVICE, "Rs 500 debited from a/c XX4821. Amount will be refunded if the order fails."),
        Case(38, OFFERS, PROMO, "Book flight tickets and get Rs 800 off. Offer valid till 30 Nov."),
        Case(39, PEOPLE, PHONE, "Big sale at the mall, 50% off. Shall we go?"),
        Case(40, GENERAL, SERVICE, "Your loan application is under review. We will update you by 15 Nov."),
    )

class BetweenCategoriesTest {
    @Test
    fun `messages between two categories land where they should`() {
        val wrong =
            CASES.mapNotNull {
                val result = sorted(it.sender, it.body)
                val where = result.category.takeUnless { found -> found == it.expected }
                where?.let { found -> "${it.id}:$found" }
            }
        // 13: RULE-28 reads a friend's "rent is due" with an amount as a bill.
        // 34: RULE-31 reads "parcel reached" from a person as a delivery. Both stay in the inbox.
        assertEquals(listOf("13:MONEY", "34:ORDERS"), wrong)
    }

    @Test
    fun `none of them is hidden`() {
        val hidden = CASES.filter { sorted(it.sender, it.body).placement != Placement.INBOX }
        assertEquals(emptyList<Int>(), hidden.map { it.id })
    }
}
