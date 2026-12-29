// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DeliveryFinderTest {
    private fun find(body: String) = findDelivery(MessageText.of(body))

    private fun deliveries(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertNotNull(find(body), "case $case") }

    private fun none(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertNull(find(body), "case $case") }

    private fun delivered(
        expected: Boolean,
        vararg bodies: String,
    ) = bodies.forEachIndexed { case, body -> assertEquals(expected, find(body)?.delivered, "case $case") }

    @Test
    fun `each wording that needs no other word is a delivery`() {
        deliveries(
            "out for delivery",
            "delivered",
            "shipped",
            "dispatched",
            "handed to the guard",
            "डिलीवरी के लिए निकला",
            "डिलीवर",
            "delivery ke liye nikla",
            "deliver ho gaya",
            "deliver hua",
            "deliver hoga",
            "Your Kartly parcel is out for delivery and will arrive today by 7 pm.",
            "आपका ऑर्डर 7714 डिलीवर कर दिया गया है।",
        )
    }

    @Test
    fun `an English parcel word with a moving word is a delivery`() {
        val things = listOf("parcel", "package", "shipment", "courier", "order")
        val states = listOf("arriving", "arrive", "on the way", "at your door", "at your gate", "reached")
        deliveries(*things.flatMap { thing -> states.map { "Your $thing $it" } }.toTypedArray())
        none("We will arrive at 5", "I reached home", "Come early in order to reach, arrive by 5")
    }

    @Test
    fun `a Hindi parcel word with a moving word is a delivery`() {
        val states =
            listOf(
                "भेज दिया",
                "भेज दी",
                "भेज दिए",
                "भेजा गया",
                "पहुँचेगा",
                "रास्ते में",
                "आएगा",
                "आएगी",
                "आएंगे",
                "आ रहा",
                "आ रही",
                "आ रहे",
            )
        deliveries(*listOf("पार्सल", "ऑर्डर").flatMap { thing -> states.map { "आपका $thing $it" } }.toTypedArray())
        none("मैं रास्ते में हूँ", "भैया आएंगे")
    }

    @Test
    fun `a Hinglish parcel word with a moving word is a delivery`() {
        val states =
            listOf(
                "bhej diya",
                "bhej di",
                "bheja gaya",
                "pahunchega",
                "raaste me",
                "raaste mein",
                "raste me",
                "raste mein",
                "aa raha",
                "aa rahi",
                "aa rahe",
                "aayega",
                "aayegi",
                "aayenge",
            )
        deliveries(*listOf("parcel", "order").flatMap { thing -> states.map { "Aapka $thing $it" } }.toTypedArray())
        none("Main raaste me hoon")
    }

    @Test
    fun `delivered is said only of what has happened`() {
        delivered(
            true,
            "Your parcel was delivered",
            "Delivered! It is with your neighbour.",
            "आपका ऑर्डर डिलीवर कर दिया गया है।",
            "पार्सल डिलीवर हो गया",
            "Parcel deliver ho gaya",
        )
        delivered(
            false,
            "Your parcel will be delivered today",
            "Parcel to be delivered today",
            "Parcel not delivered",
            "Parcel could not be delivered",
            "Parcel wasn't delivered",
            "Parcel undelivered, not delivered",
            "If delivered, reply YES",
            "अगर पार्सल डिलीवर हो गया तो बताएं",
            "पार्सल डिलीवर होगा",
            "Parcel is out for delivery",
        )
    }

    @Test
    fun `cash on delivery alone is not a delivery`() {
        none("Pay by cash on delivery", "Your parcel is undelivered")
    }
}
