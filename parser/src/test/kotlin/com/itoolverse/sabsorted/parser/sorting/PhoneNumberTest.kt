// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Category.MONEY
import com.itoolverse.sabsorted.parser.Category.ORDERS
import com.itoolverse.sabsorted.parser.Category.PEOPLE
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.Tag
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

private class Text(
    val id: Int,
    val expected: Category,
    val body: String,
)

/**
 * Made-up messages from phone numbers: 1 to 10 from friends or family, 11 to 20 from small businesses.
 * A friend's talk of a bill or a parcel is read like a shop's, unless it asks for money: a notice read
 * as talk is the worse mistake, and both stay in the inbox.
 */
private val TEXTS =
    listOf(
        Text(1, MONEY, "Mom, the electricity bill is due tomorrow, shall I pay it?"),
        Text(2, PEOPLE, "Bhai mera recharge khatam hone wala hai, 299 wala kara de"),
        Text(3, ORDERS, "Did you order the cake? It should be confirmed by evening."),
        Text(4, MONEY, "Papa, my school fee of Rs 4000 is due on Friday"),
        Text(5, ORDERS, "क्या आपका पार्सल पहुंच गया?"),
        Text(6, ORDERS, "Didi ka parcel aa gaya, gate par delivered ho gaya"),
        Text(7, ORDERS, "I have booked the appointment for dad, it is confirmed"),
        Text(8, MONEY, "Kal rent due hai yaar, Rs 5000 bhej dena"),
        Text(9, MONEY, "मम्मी, बिजली का बिल 900 रुपये बकाया है"),
        Text(10, ORDERS, "Our order was cancelled, ordering again tonight"),
        Text(11, ORDERS, "Sharma Tailors: your order is packed and ready for pickup."),
        Text(12, ORDERS, "Your gas cylinder booking is confirmed. Delivery boy will call."),
        Text(13, ORDERS, "Aapka order raaste mein hai, 10 minute mein pahunchega."),
        Text(14, ORDERS, "आपका पार्सल भेज दिया गया है।"),
        Text(15, ORDERS, "Dakiya Express: we have your parcel, it is out for delivery today."),
        Text(16, MONEY, "Fresh Dairy: your milk bill of Rs 1,250 is due on 5 Dec."),
        Text(17, MONEY, "Aapka cable recharge Rs 350 due hai, aaj hi bharein."),
        Text(18, MONEY, "City Gym: membership fee of Rs 900 is due on 1 Dec."),
        Text(19, MONEY, "प्रिय ग्राहक, आपका पानी का बिल ₹420 बकाया है।"),
        Text(20, ORDERS, "Dr Rao Clinic: your appointment is confirmed for 5 pm. Reply if you cannot come."),
    )

class PhoneNumberTest {
    @Test
    fun `messages from phone numbers land where they should`() {
        val results = TEXTS.map { it to sorted(PHONE, it.body) }
        val wrong = results.filter { it.first.expected != it.second.category }
        assertEquals(emptyList<String>(), wrong.map { "${it.first.id}:${it.second.category}" })
        assertEquals(emptyList<Int>(), results.filter { it.second.placement != Placement.INBOX }.map { it.first.id })
    }

    @Test
    fun `asking a person for money is no bill, and leaves no due tag or date`() {
        val asked =
            listOf(
                "Can you send me Rs 500 by Friday? Rent is due.",
                "Ghar ka rent due hai, Rs 8000 transfer kar do",
                "Rent is due, give me Rs 500",
                "Rent is due, lend me Rs 500",
                "Can you pay the Rs 500 bill? It is due today",
                "Could you pay the Rs 500 bill? It is due today",
                "Mujhe Rs 500 bhej, bill due hai",
                "Rs 500 ka bill due hai, bhej do",
                "Rs 500 ka bill due hai, de do",
                "मुझे 500 रुपये भेज देना, बिल बकाया है",
                "बिल के 500 रुपये बकाया हैं, भेज दो",
                "बिल के 500 रुपये बकाया हैं, दे दो",
            )
        val results = asked.map { sorted(PHONE, it) }
        assertEquals(List(asked.size) { PEOPLE }, results.map { it.category })
        assertEquals(emptyList<Tag>(), results.flatMap { it.tags })
        assertEquals(emptyList<Any>(), results.mapNotNull { it.dates.dueDate })
    }

    @Test
    fun `a notice stays a bill, also when it has the words of asking`() {
        val notices =
            listOf(
                "Dear parent, tuition fee of Rs 2000 for your child is due on 10 Dec",
                "Newspaper bill Rs 240 due. Please pay me at the shop",
                "Water can bill Rs 180 due hai. Thank you bhai",
                "Your broadband bill of Rs 799 is due on 15 Dec. Questions? Call ${phoneSender(n = 23).takeLast(10)}",
                "Dear Sir, your bill of Rs 500 is due. Please send me the receipt",
                "Customer, your bill of Rs 500 is due, you can send me a query",
                "Demo Studio: your fee of Rs 500 is due, send me a message to renew",
                "Your bill of Rs 500 is due, send me the payment or contact ${phoneSender(n = 23).takeLast(10)}",
            )
        val results = notices.map { sorted(PHONE, it) }
        assertEquals(List(notices.size) { MONEY }, results.map { it.category })
        assertEquals(List(notices.size) { listOf(Tag.DUE) }, results.map { it.tags })
        assertNotNull(results.first().dates.dueDate)
    }

    @Test
    fun `a delivery or an order from a phone number is read as one`() {
        val notices =
            listOf(
                "Your parcel is out for delivery. Will you be at home?",
                "Your order of 2 cakes is confirmed. My Bakery thanks you!",
                "Your mother's parcel reached? Tell me.",
            )
        assertEquals(List(notices.size) { ORDERS }, notices.map { sorted(PHONE, it).category })
    }

    @Test
    fun `a business header is never read as asking a person`() {
        assertEquals(MONEY, sorted(SERVICE, "Send me nothing: Rs 90 bill is due on 2 Jan.").category)
    }
}
