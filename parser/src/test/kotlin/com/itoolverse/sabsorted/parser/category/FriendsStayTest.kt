// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What friends say of parcels and orders, and business words that only look like orders, trips or offers. */
class FriendsStayTest {
    private val business = SenderKind.BUSINESS_HEADER
    private val person = SenderKind.PHONE_NUMBER

    private fun claimed(
        body: String,
        sender: SenderKind,
    ): Boolean {
        val text = MessageText.of(body)
        val found = listOf(findOrder(text, sender), findDelivery(text, sender), findTravel(text, sender))
        return found.any { it != null }
    }

    private fun none(
        sender: SenderKind,
        vararg bodies: String,
    ) = assertEquals(emptyList<Int>(), bodies.indices.filter { claimed(bodies[it], sender) })

    @Test
    fun `friends stay in People`() {
        none(
            person,
            "Order ready hai kya?",
            "Bhai order pack kar diya, ab nikal raha hoon",
            "Trip fix ho gayi, order karo pizza",
            "Order karne ke liye place nahi hai table pe",
            "Booking ke time place nahi mila, khade khade aaye",
            "Aaj order place nahi karunga, ghar ka khana khaunga",
            "Aapka parcel aa gaya, neeche se le lo",
            "Aapke order aa gaya kya? Mera nahi aaya",
            "Shaadi ki date tay ho gayi, sabko bulane ka order do",
            "मेरा ऑर्डर तैयार है क्या?",
            "Your order is ready bro, come eat",
            "Aapki booking fix ho gayi hai uncle, halwai ko bata diya",
            "Maine cylinder book kar diya, aa gaya kya?",
            "Kal train cancel karke bus se aa jao",
            "Return pickup scheduled hai kal, tum ghar pe rehna",
            "Tera parcel dispatch ho gaya",
            "Order ka delivery boy aaya tha",
            "Cylinder delivered ho gaya beta",
        )
    }

    @Test
    fun `a shop name, an order number or a number to call shows a seller at a phone number`() {
        val told =
            listOf(
                "Sharma Kirana: aapka order ready hai",
                "Aapka order 48213 pack ho gaya hai",
                "Aapka parcel aaya hai. Call ${phoneSender(n = 1)}",
                "Bharat Gas: सिलेंडर आज डिलीवर होगा",
            )
        assertEquals(emptyList<Int>(), told.indices.filterNot { claimed(told[it], person) })
    }

    @Test
    fun `business words that only look like a trip or an order`() {
        none(
            business,
            "Train your staff online. Cancel anytime.",
            "We train you in 30 days, no delay in certificates.",
            "Order ke liye godown me place nahi hai.",
            "Aapki cylinder booking ke liye KYC zaroori hai.",
            "Join as delivery boy, we will train you.",
            "Place your order, space is not the problem: place nahi.",
        )
        val text = MessageText.of("प्रसाद कूपन काउंटर पर मिलेंगे।")
        assertEquals(null, findOffer(text))
    }
}
