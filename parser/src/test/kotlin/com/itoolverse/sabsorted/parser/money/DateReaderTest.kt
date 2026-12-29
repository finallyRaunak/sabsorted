// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.DateDetails
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.datesIn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime

private val ARRIVAL = LocalDate.of(2026, 12, 12)

class DateReaderTest {
    private fun read(
        body: String,
        isDelivery: Boolean = false,
    ): DateDetails {
        val text = MessageText.of(body)
        val dates = datesIn(text, ARRIVAL)
        val movement = findMovement(text, SenderKind.BUSINESS_HEADER)
        val bill = findBill(text, SenderKind.BUSINESS_HEADER, dates)
        return readDates(text, dates, movement, bill, isDelivery, ARRIVAL)
    }

    private fun day(
        month: Int,
        day: Int,
    ) = LocalDate.of(2026, month, day)

    @Test
    fun `a spend keeps its own date however late it arrives`() {
        val read = read("Rs 500 spent on card XX4821 on 16-11-26")
        assertEquals(day(11, 16), read.transactionDate)
        assertTrue(read.transactionDateStated)
    }

    @Test
    fun `the arrival date stands in when no date is stated, and is marked`() {
        val read = read("Rs 500 debited from a/c XX4821")
        assertEquals(ARRIVAL, read.transactionDate)
        assertFalse(read.transactionDateStated)
    }

    @Test
    fun `a due date is never the transaction date`() {
        val read = read("Rs 500 spent on card XX4821. Bill of Rs 500 is due on 25-12-26")
        assertEquals(day(12, 25), read.dueDate)
        assertEquals(ARRIVAL, read.transactionDate)
        assertFalse(read.transactionDateStated)
        val bill = read("Card XX4821 bill of Rs 500 is due on 05-12-26")
        assertNull(bill.transactionDate)
        assertEquals(day(12, 5), bill.dueDate)
    }

    @Test
    fun `dates that are not when the money moved are left alone`() {
        val bodies =
            listOf(
                "Rs 500 debited from a/c XX4821. Offer valid till 10 Dec",
                "Rs 500 debited from a/c XX4821 for bill dated 01-11-26",
                "Rs 500 debited from a/c XX4821, next on 05-01-27",
                "Rs 500 debited from a/c XX4821 for period 01-11-26 to 30-11-26",
                "Rs 500 debited from a/c XX4821 on 01-12-26 or 02-12-26",
                "Rs 500 debited from a/c XX4821, pack expires 10-12-26",
                "Rs 500 debited from a/c XX4821, balance as of 10-12-26",
                "Rs 500 debited from a/c XX4821. Due date 10-12-26",
            )
        bodies.forEachIndexed { case, body -> assertFalse(read(body).transactionDateStated, "case $case") }
    }

    @Test
    fun `the date of a bill paper does not unsettle the date of the movement`() {
        val read = read("Rs 500 debited from a/c XX4821 on 16-11-26. Bill date 01-11-26")
        assertEquals(day(11, 16), read.transactionDate)
    }

    @Test
    fun `the next due date is not the day the money was paid`() {
        val paid =
            listOf(
                "Paid Rs 2,000 to your credit card XX4821 on 08-12-26. Next due date 05-01-27",
                "Your EMI of Rs 2,000 debited from a/c XX4821 on 08-12-26. Next EMI due date is 05-01-27",
                "Bill payment of Rs 799 successful on 08-12-26. Next due date is 05-01-27",
                "Recharge of Rs 299 successful on 08-12-26. Plan expires on 05-01-27",
                "Bill payment of Rs 799 successful on 08-12-26, next due date 05-01-27",
            )
        paid.forEachIndexed { case, body ->
            val read = read(body)
            assertEquals(LocalDate.of(2027, 1, 5), read.dueDate, "case $case")
            assertTrue(!read.transactionDateStated || read.transactionDate == day(12, 8), "case $case")
        }
        assertNull(read("Paid Rs 799 on 08-12-26. Next bill due soon.").dueDate)
        assertEquals(day(12, 25), read("Your EMI of Rs 500 will be debited on 25-12-26").dueDate)
    }

    @Test
    fun `a due date is taken from its own sentence and comma part, and from after the due word`() {
        assertEquals(day(12, 25), read("Card bill of Rs 500, statement 01-12-26, due 25-12-26").dueDate)
        assertEquals(day(12, 25), read("Card bill 01-12-26 due 25-12-26 Rs 500").dueDate)
    }

    @Test
    fun `the day something was ordered or booked is not the delivery date`() {
        val bodies =
            listOf(
                "Your order dated 05-12-26 has been delivered",
                "Your order of 05-12-26 has been delivered",
                "Order placed on 05-12-26 is delivered",
                "Order you ordered on 05-12-26 is delivered",
                "LPG cylinder against booking dated 05-12-26 is delivered",
                "ऑर्डर 5 दिसंबर को बुक हुआ था, डिलीवर हो गया",
            )
        bodies.forEachIndexed { case, body ->
            assertNull(read(body, isDelivery = true).delivery?.expectedDate, "case $case")
        }
    }

    @Test
    fun `a line that begins with on, or holds only a date, dates the movement`() {
        val bodies =
            listOf(
                "Sent Rs.500\nFrom Demo Bank A/C *4821\nTo RAMESH KUMAR\nOn 05/12/26",
                "Rs 500 debited from a/c XX4821\n05-12-26\nBal Rs 900",
            )
        bodies.forEachIndexed { case, body -> assertEquals(day(12, 5), read(body).transactionDate, "case $case") }
    }

    @Test
    fun `a word about paying does not hide a date that a due word stands before`() {
        val bodies =
            listOf(
                "Your post paid bill of Rs 500 is due on 15-12-26",
                "Pay your paid subscription bill of Rs 500 due on 15-12-26",
            )
        bodies.forEachIndexed { case, body -> assertEquals(day(12, 15), read(body).dueDate, "case $case") }
    }

    @Test
    fun `a delivery still expected keeps its date beside a booking`() {
        val bodies =
            listOf(
                "Your booking will be delivered on 12 Dec",
                "Your booking ID 123 will be delivered on 12 Dec",
                "Booking #9 delivery expected on 12 Dec",
                "Your cylinder booking is confirmed and will be delivered on 12 Dec",
                "Expected delivery date of 12 Dec",
                "Your parcel will be delivered on the morning of 12 Dec",
                "आपकी बुकिंग 12 दिसंबर को डिलीवर होगी",
            )
        bodies.forEachIndexed { case, body ->
            assertEquals(day(12, 12), read(body, isDelivery = true).delivery?.expectedDate, "case $case")
        }
    }

    @Test
    fun `the day beside booked on or booking of is not the delivery date`() {
        val bodies =
            listOf(
                "Cylinder booked on 12-12-26 will be delivered",
                "Cylinder booking on 12-12-26 will be delivered",
                "Delivery for your booking of 12-12-26",
                "Delivery of your parcel of 12-12-26",
            )
        bodies.forEachIndexed { case, body ->
            assertNull(read(body, isDelivery = true).delivery?.expectedDate, "case $case")
        }
    }

    @Test
    fun `a line that begins with on dates a movement only when nothing else is on it`() {
        val debit = "Rs 500 debited from a/c XX4821\n"
        val revised = read(debit + "On 01-11-26, we revised charges.")
        assertFalse(revised.transactionDateStated)
        listOf("On 01-12-26 14:05", "On 01-12-26 at 14:05:22", "On 01-12-26.", "01-12-26 14:05 hrs")
            .forEachIndexed { case, line ->
                assertEquals(day(12, 1), read(debit + line).transactionDate, "case $case")
            }
    }

    @Test
    fun `kal is tomorrow beside a due word and yesterday beside a movement`() {
        assertEquals(day(12, 13), read("Aapka recharge kal khatam hoga. Rs 299 ka recharge karein").dueDate)
        assertEquals(day(12, 11), read("Kal aapke a/c XX4821 se Rs 350 kat gaye").transactionDate)
    }

    @Test
    fun `without a movement a payment or refund keeps the date after on`() {
        assertEquals(day(11, 17), read("Your refund of Rs 649 was sent to your bank on 17-11-2026").transactionDate)
        assertNull(read("Balance in a/c XX4821 as on 07-12-26 is Rs 500").transactionDate)
        assertNull(read("Your refund of Rs 649 will reach you on 17-12-2026").transactionDate)
    }

    @Test
    fun `a delivery keeps the expected date and time it states`() {
        val read = read("Your parcel will be delivered tomorrow by 7 pm", isDelivery = true).delivery
        assertEquals(day(12, 13), read?.expectedDate)
        assertEquals(LocalTime.of(19, 0), read?.expectedTime)
        assertFalse(read?.delivered == true)
        assertEquals(day(12, 13), read("aapka parcel kal aayega", isDelivery = true).delivery?.expectedDate)
    }

    @Test
    fun `nothing is made up for a delivery`() {
        val bare = read("Your order is out for delivery", isDelivery = true).delivery
        assertNull(bare?.expectedDate)
        assertNull(bare?.expectedTime)
        val shipped = read("Your order was shipped on 10-12-26", isDelivery = true).delivery
        assertNull(shipped?.expectedDate)
        assertTrue(read("Your parcel was delivered", isDelivery = true).delivery?.delivered == true)
        assertNull(read("Your parcel is out for delivery").delivery)
        assertNull(read("Your parcel will be delivered after 2 pm", isDelivery = true).delivery?.expectedTime)
        val returnable = read("Your parcel was delivered, return it by 20-12-26", isDelivery = true).delivery
        assertNull(returnable?.expectedDate)
    }
}
