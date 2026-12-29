// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OrderFinderTest {
    private fun find(
        body: String,
        sender: SenderKind = SenderKind.BUSINESS_HEADER,
    ) = findOrder(MessageText.of(body), sender)

    private fun orders(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertNotNull(find(body), "case $case") }

    private fun none(
        vararg bodies: String,
        sender: SenderKind = SenderKind.BUSINESS_HEADER,
    ) = bodies.forEachIndexed { case, body -> assertNull(find(body, sender), "case $case") }

    private val things =
        listOf("order", "orders", "booking", "appointment", "reservation", "ticket", "tickets") +
            listOf("ऑर्डर", "बुकिंग", "अपॉइंटमेंट", "टिकट", "टिकटें")

    @Test
    fun `each thing with a state is an order`() {
        orders(*things.map { "Your $it is confirmed" }.toTypedArray())
    }

    @Test
    fun `each state makes an order`() {
        val states =
            listOf(
                "placed",
                "confirmed",
                "received",
                "cancelled",
                "scheduled",
                "rescheduled",
                "packed",
                "return",
                "pickup",
                "booked",
                "बुक",
                "book hua",
                "book ho",
                "मिल गया",
                "पक्का",
                "पक्की",
                "पक्के",
                "कन्फ़र्म",
                "रद्द",
                "confirm ho",
                "confirm hua",
                "cancel ho",
                "cancel hua",
            )
        orders(*states.map { "order $it" }.toTypedArray())
    }

    @Test
    fun `an invitation to book is not an order`() {
        none("टिकट बुक करें", "Ticket book karein", "अपॉइंटमेंट बुक कीजिए", "Order now", "Your cart is waiting")
    }

    @Test
    fun `the state must be within eight words`() {
        orders("order a b c d e f g h placed")
        none("order a b c d e f g h i placed", "In order to get your seat confirmed, call")
    }

    @Test
    fun `a ticket from a phone number does not count`() {
        none("ticket booked", "tickets confirmed", "टिकट बुक", sender = SenderKind.PHONE_NUMBER)
        assertNotNull(find("Your room booking is confirmed", SenderKind.PHONE_NUMBER))
    }

    @Test
    fun `law and order is no order`() {
        none("Law and order meeting confirmed")
    }

    @Test
    fun `the quoted words run from the first that decides to the second`() {
        val one = requireNotNull(find("Your order 4821 has been placed"))
        assertEquals(1 to 5, one.first to one.last)
        val two = requireNotNull(find("Your order. Placed today"))
        assertEquals(2 to 2, two.first to two.last)
    }
}
