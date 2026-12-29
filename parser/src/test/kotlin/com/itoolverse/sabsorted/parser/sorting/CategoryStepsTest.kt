// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.BillKind
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.Moves
import com.itoolverse.sabsorted.parser.PersonDecisions
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SortResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

private const val CODE = "482915 is your OTP."
private const val REFUND = "Refund of Rs 899 for order 7690 credited to your a/c."
private const val DEBIT = "Rs 1,240.00 debited from a/c ending 4821 at Green Leaf Cafe on 27-Dec."
private const val BILL = "Suvidha Power bill of Rs 2,180 is due on 2 Jan."
private const val TRIP = "PNR 4827193650: your train departs at 10:30."
private const val PARCEL = "Your Kartly parcel is out for delivery."
private const val BOOKING = "Your appointment is confirmed for Monday."
private const val OFFER = "Two teas for the price of one till Monday."
private const val PLAIN = "Your documents are under review."

class CategoryStepsTest {
    private fun check(
        result: SortResult,
        category: Category,
        reason: Reason,
    ) {
        assertEquals(reason, result.reason)
        assertEquals(category, result.category)
        assertEquals(Placement.INBOX, result.placement)
    }

    private fun moved(
        message: Category? = null,
        sender: Category? = null,
    ) = PersonDecisions(moves = Moves(message, sender))

    @Test
    fun `step 8 keeps the category a message was moved to, before the sender's choice`() {
        val result = sorted(SERVICE, CODE, decisions = moved(Category.MONEY, Category.OFFERS))
        check(result, Category.MONEY, Reason.USER_MOVED_MESSAGE)
        assertEquals(Category.OTP, result.byRules.category)
        assertEquals(Reason.OTP_FOUND, result.byRules.reason)
    }

    @Test
    fun `step 9 uses the sender's choice`() {
        check(
            sorted(SERVICE, CODE, decisions = moved(sender = Category.OFFERS)),
            Category.OFFERS,
            Reason.USER_MOVED_SENDER,
        )
    }

    @Test
    fun `step 10 comes after the person's moves and before a contact`() {
        val failing = MessageSorter(LIST) { throw IllegalStateException() }
        val plain = failing.sort(message(PHONE, "Saturday works."), CONTACT)
        check(plain, Category.GENERAL, Reason.SORTING_FAILED)
        val kept = failing.sort(message(PHONE, "Saturday works."), CONTACT, moved(sender = Category.ORDERS))
        check(kept, Category.ORDERS, Reason.USER_MOVED_SENDER)
    }

    @Test
    fun `step 11 a saved contact stays in People even with a code`() {
        val result = sorted(PHONE, CODE, facts = CONTACT)
        check(result, Category.PEOPLE, Reason.SAVED_CONTACT)
        assertEquals(1, result.codes.codes.size)
    }

    @Test
    fun `step 12 a code, before refund wording`() {
        val result = sorted(SERVICE, CODE)
        check(result, Category.OTP, Reason.OTP_FOUND)
        assertEquals("OTP", result.evidence.words)
        check(sorted(SERVICE, "$REFUND OTP 482915."), Category.OTP, Reason.OTP_FOUND)
    }

    @Test
    fun `step 13 a refund, before money moved`() {
        val result = sorted(SERVICE, REFUND)
        check(result, Category.ORDERS, Reason.REFUND_UPDATE)
        assertEquals("Refund", result.evidence.words)
    }

    @Test
    fun `step 14 money moved, before a bill`() {
        val result = sorted(SERVICE, DEBIT)
        check(result, Category.MONEY, Reason.MONEY_MOVED)
        assertEquals("debited", result.evidence.words)
        check(sorted(SERVICE, "$DEBIT Your card bill of Rs 2,180 is due on 2 Jan."), Category.MONEY, Reason.MONEY_MOVED)
    }

    @Test
    fun `step 15 a bill due, before a trip`() {
        val result = sorted(SERVICE, BILL)
        check(result, Category.MONEY, Reason.BILL_DUE)
        assertEquals(BillKind.BILL, result.evidence.bill)
        assertEquals("due", result.evidence.words)
        check(sorted(SERVICE, "$TRIP $BILL"), Category.MONEY, Reason.BILL_DUE)
    }

    @Test
    fun `step 16 a trip, before a delivery`() {
        check(sorted(SERVICE, TRIP), Category.ORDERS, Reason.TRAVEL_UPDATE)
        check(sorted(SERVICE, "$TRIP $PARCEL"), Category.ORDERS, Reason.TRAVEL_UPDATE)
    }

    @Test
    fun `step 17 a delivery, before an order`() {
        check(sorted(SERVICE, PARCEL), Category.ORDERS, Reason.DELIVERY_UPDATE)
        check(sorted(SERVICE, "Your order is confirmed. $PARCEL"), Category.ORDERS, Reason.DELIVERY_UPDATE)
    }

    @Test
    fun `step 18 a booking, before the government ending`() {
        check(sorted(SERVICE, BOOKING), Category.ORDERS, Reason.ORDER_UPDATE)
        check(sorted(GOVERNMENT, BOOKING), Category.ORDERS, Reason.ORDER_UPDATE)
    }

    @Test
    fun `step 19 the government ending, before offer words`() {
        check(sorted(GOVERNMENT, "Free health camp in your ward."), Category.GENERAL, Reason.ENDING_GOVERNMENT)
        check(sorted(GOVERNMENT, OFFER), Category.GENERAL, Reason.ENDING_GOVERNMENT)
    }

    @Test
    fun `step 20 the promotional ending, before offer words`() {
        check(sorted(PROMO, "Visit our new store this weekend."), Category.OFFERS, Reason.ENDING_PROMOTIONAL)
        check(sorted(PROMO, OFFER), Category.OFFERS, Reason.ENDING_PROMOTIONAL)
    }

    @Test
    fun `step 21 offer words, before the sender list`() {
        check(sorted(SERVICE, OFFER), Category.OFFERS, Reason.OFFER_WORDS)
        check(sorted(LISTED, OFFER), Category.OFFERS, Reason.OFFER_WORDS)
    }

    @Test
    fun `step 21 does not move a phone number's message or one that speaks of money moving`() {
        check(sorted(PHONE, OFFER), Category.PEOPLE, Reason.PERSON_NUMBER)
        val promised = "Get Rs 100 cashback credited to your wallet on your next order."
        check(sorted(SERVICE, promised), Category.GENERAL, Reason.NOTHING_MATCHED)
    }

    @Test
    fun `step 22 the listed sender`() {
        val result = sorted(LISTED, PLAIN)
        check(result, Category.MONEY, Reason.SENDER_IN_LIST)
        assertEquals("nila", result.sender.brandId)
    }

    @Test
    fun `step 23 a phone number never gets a brand`() {
        val result = sorted(PHONE, "Meet me outside Nila Bank.")
        check(result, Category.PEOPLE, Reason.PERSON_NUMBER)
        assertNull(result.sender.brandId)
        assertNull(result.sender.brandName)
    }

    @Test
    fun `step 24 nothing matched`() {
        check(sorted(SERVICE, PLAIN), Category.GENERAL, Reason.NOTHING_MATCHED)
        check(sorted(null, ""), Category.GENERAL, Reason.NOTHING_MATCHED)
    }

    @Test
    fun `a promotional sender needs a reference for a delivery, a booking and a trip`() {
        for (body in listOf(PARCEL, BOOKING, "Your train ticket is booked, seat 14.")) {
            check(sorted(PROMO, body), Category.OFFERS, Reason.ENDING_PROMOTIONAL)
        }
        check(sorted(PROMO, "Order 48291 is out for delivery."), Category.ORDERS, Reason.DELIVERY_UPDATE)
        check(sorted(PROMO, "Booking no 48291 is confirmed."), Category.ORDERS, Reason.ORDER_UPDATE)
        check(sorted(PROMO, TRIP), Category.ORDERS, Reason.TRAVEL_UPDATE)
    }

    @Test
    fun `a promotional sender needs an amount and a due date for a bill`() {
        val noDate = sorted(PROMO, "Your plan expires soon. Recharge with Rs 299.")
        check(noDate, Category.OFFERS, Reason.ENDING_PROMOTIONAL)
        assertNull(noDate.dates.dueDate)
        check(sorted(PROMO, BILL), Category.MONEY, Reason.BILL_DUE)
    }

    @Test
    fun `a promotional sender's money movement and code count as written`() {
        check(sorted(PROMO, DEBIT), Category.MONEY, Reason.MONEY_MOVED)
        check(sorted(PROMO, CODE), Category.OTP, Reason.OTP_FOUND)
    }
}
