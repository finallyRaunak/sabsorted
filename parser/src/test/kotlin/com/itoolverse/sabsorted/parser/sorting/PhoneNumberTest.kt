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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

private class Text(
    val id: Int,
    val expected: Category,
    val body: String,
)

/** Made-up messages from phone numbers: 1 to 10 from friends or family, 11 to 20 from small businesses. */
private val TEXTS =
    listOf(
        Text(1, PEOPLE, "Mom, the electricity bill is due tomorrow, shall I pay it?"),
        Text(2, PEOPLE, "Bhai mera recharge khatam hone wala hai, 299 wala kara de"),
        Text(3, PEOPLE, "Did you order the cake? It should be confirmed by evening."),
        Text(4, PEOPLE, "Papa, my school fee of Rs 4000 is due on Friday"),
        Text(5, PEOPLE, "क्या आपका पार्सल पहुंच गया?"),
        Text(6, PEOPLE, "Didi ka parcel aa gaya, gate par delivered ho gaya"),
        Text(7, PEOPLE, "I have booked the appointment for dad, it is confirmed"),
        Text(8, PEOPLE, "Kal rent due hai yaar, Rs 5000 bhej dena"),
        Text(9, PEOPLE, "मम्मी, बिजली का बिल 900 रुपये बकाया है"),
        // `our` is not among the words that mark a friend's order: a shop says it too.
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
    fun `a friend's bill leaves no due tag and no due date`() {
        val result = sorted(PHONE, "Can you send me Rs 500 by Friday? Rent is due.")
        assertEquals(Category.PEOPLE, result.category)
        assertEquals(emptyList<Tag>(), result.tags)
        assertNull(result.dates.dueDate)
    }

    @Test
    fun `a notice from a phone number stays what it is`() {
        val parcel = sorted(PHONE, "Your parcel is out for delivery, call 9000000000")
        assertEquals(ORDERS, parcel.category)
        val bill = sorted(PHONE, "Dear customer, your electricity bill of Rs 799 is due on 15 Dec")
        assertEquals(MONEY, bill.category)
    }

    @Test
    fun `a delivery or an order is a friend's only for a question, a relative or my`() {
        val notices =
            listOf(
                "Dakiya Express: I am at your gate with your parcel. Call +91 55500 00002.",
                "Your parcel is out for delivery, call me on 9000000000",
                "Your courier parcel reached Main Gate.",
                "मैं गेट पर हूँ, आपका पार्सल डिलीवर करना है।",
                "We have shipped your order.",
            )
        assertEquals(List(notices.size) { ORDERS }, notices.map { sorted(PHONE, it).category })
        val talk =
            listOf(
                "My parcel is out for delivery",
                "Mera order confirm ho gaya",
                "मेरा पार्सल भेज दिया गया है",
                "Is your order confirmed?",
                "Bhaiya, the parcel is out for delivery",
            )
        assertEquals(List(talk.size) { PEOPLE }, talk.map { sorted(PHONE, it).category })
    }

    @Test
    fun `a bill is a friend's also when the writer says I or me, but never for main`() {
        val talk =
            listOf(
                "I have a phone bill of Rs 500 due on Friday",
                "The bill of Rs 500 is due, send it to me",
                "Mujhe bijli bill Rs 500 bharna hai, last date kal hai",
                "मुझे 500 रुपये का बिल भरना है, आखिरी तारीख कल है",
            )
        assertEquals(List(talk.size) { PEOPLE }, talk.map { sorted(PHONE, it).category })
        val notice = "Main Road Cable: your bill of Rs 350 is due on 5 Dec."
        assertEquals(MONEY, sorted(PHONE, notice).category)
    }

    @Test
    fun `a business header is not read as a friend`() {
        assertEquals(MONEY, sorted(SERVICE, "Is your bill paid? Rs 90 is due on 2 Jan.").category)
    }
}
