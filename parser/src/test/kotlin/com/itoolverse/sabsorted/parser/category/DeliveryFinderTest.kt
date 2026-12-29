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

class DeliveryFinderTest {
    private fun find(
        body: String,
        sender: SenderKind = SenderKind.BUSINESS_HEADER,
    ) = findDelivery(MessageText.of(body), sender)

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
            "deliver kar diya",
            "delivery kar di",
            "delivery kar diye",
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
        none("Pay by cash on delivery")
    }

    @Test
    fun `a denial, a question or a time still to come is not delivered`() {
        delivered(
            false,
            "आपका पार्सल डिलीवर कर दिया जाएगा",
            "आपका पार्सल डिलीवर कर दी जाएगी",
            "parcel deliver hua nahi",
            "पार्सल डिलीवर हुआ नहीं",
            "Parcel deliver hua kya?",
            "Was your parcel delivered?",
            "Delivered: No",
            "Your order is being delivered today",
            "It can be delivered after 6 pm",
            "It may be delivered today",
            "Get your order delivered in 10 minutes",
            "Once delivered, rate us",
            "only when your order is delivered",
            "until the parcel is delivered",
            "till your parcel is delivered",
            "after your parcel is delivered",
            "Parcel never delivered",
            "Parcel was to have been delivered",
            "parcel deliver kar diya jayega",
            "delivery kar di jayegi",
        )
    }

    @Test
    fun `what has happened stays delivered`() {
        delivered(
            true,
            "Your parcel has been delivered",
            "Your parcel was delivered",
            "Parcel delivered to the wrong address",
            "parcel deliver kar diya",
            "parcel deliver kar di",
            "delivery kar diye",
        )
    }

    @Test
    fun `a person's own words are not a delivery`() {
        val talk =
            listOf(
                "Please order food, I will arrive by 9",
                "Khana order kar do, mehmaan aa rahe hain",
                "Order mat karna, main aa raha hoon",
                "बाहर से ऑर्डर मत करना, पापा आ रहे हैं",
                "Did you order the cake? Mom is arriving tomorrow.",
                "Parcel aaya kya? Main raaste me hoon",
                "Law and order situation is bad, police reached late",
                "I delivered the talk",
                "Aunty delivered a baby girl",
                "I shipped it",
            )
        talk.forEachIndexed { case, body -> assertNull(find(body, SenderKind.PHONE_NUMBER), "case $case") }
    }

    @Test
    fun `a parcel told of by a phone number is a delivery`() {
        val told = listOf("Your order 7714 is on the way", "Parcel delivered at the gate", "Out for delivery")
        told.forEachIndexed { case, body -> assertNotNull(find(body, SenderKind.PHONE_NUMBER), "case $case") }
        assertEquals(true, find("Parcel delivered at the gate", SenderKind.PHONE_NUMBER)?.delivered)
    }

    @Test
    fun `law and order is no order from any sender`() {
        none("Law and order situation is bad, police reached late")
    }

    @Test
    fun `the quoted words run from the first that decides to the second`() {
        fun quoted(
            body: String,
            sender: SenderKind = SenderKind.BUSINESS_HEADER,
        ) = requireNotNull(find(body, sender)).words.let { it.first to it.last }
        assertEquals(1 to 13, quoted("Your parcel with the blue box and two small bags is on the way"))
        assertEquals(2 to 4, quoted("Your parcel. On the way"))
        assertEquals(0 to 1, quoted("Parcel delivered at the gate", SenderKind.PHONE_NUMBER))
    }

    @Test
    fun `a house number, a remark or a later question leaves it delivered`() {
        delivered(
            true,
            "Your parcel was delivered to no. 12",
            "Parcel delivered at no 4 gate",
            "Parcel delivered, no signature needed",
            "Your order is delivered, how was it?",
        )
        delivered(false, "Parcel delivered kya", "पार्सल डिलीवर हुआ क्या", "Delivered: no need")
    }

    @Test
    fun `a delivery that did not happen is a delivery and not delivered`() {
        delivered(
            false,
            "We tried to deliver your shipment today but you were not available. We will try again tomorrow.",
            "We attempted to deliver your parcel",
            "Delivery attempt failed",
            "We were unable to deliver your package",
            "Courier could not deliver it",
            "Your parcel could not be delivered",
            "Your parcel is undelivered",
        )
        assertEquals(false, find("Tried to deliver your parcel", SenderKind.PHONE_NUMBER)?.delivered)
        val talk = listOf("I tried to deliver the news", "Unable to deliver. Parcel kal", "It went undelivered")
        talk.forEachIndexed { case, body -> assertNull(find(body, SenderKind.PHONE_NUMBER), "case $case") }
    }

    @Test
    fun `an undelivered email, message or statement is no parcel`() {
        none(
            "We were unable to deliver your e-statement to your email ID",
            "We could not deliver your SMS alert",
            "Your message is undelivered",
            "Your e-mail could not be delivered",
            "Delivery attempt of your mail",
            "We tried to deliver a statement",
            "Attempted to deliver an alert",
        )
        delivered(false, "Your parcel could not be delivered. SMS us to retry")
    }
}
