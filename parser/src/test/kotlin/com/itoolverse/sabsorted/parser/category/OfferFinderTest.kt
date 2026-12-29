// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OfferFinderTest {
    private fun find(body: String) = findOffer(MessageText.of(body))

    private fun offers(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertNotNull(find(body), "case $case") }

    private fun none(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertNull(find(body), "case $case") }

    @Test
    fun `each wording that is enough alone`() {
        offers(
            "30% off today",
            "discount on books",
            "cashback for you",
            "कैशबैक पाएँ",
            "your coupon",
            "promo code XY",
            "buy 1 get 1",
            "Two teas for the price of one till Monday.",
            "flat Rs 200 off",
            "Rs 200 flat off",
            "pre-approved loan",
            "Nila Bank: pre-approved loan of Rs 5,00,000 for you. Apply now.",
            "Pay now and get 10% off your next order.",
        )
        none("Flat no 4, switch off the light", "Rs 200 off the bill")
    }

    @Test
    fun `free counts near a word for getting`() {
        val near = listOf("get", "buy", "पाएं", "पाओ", "पाइए", "paayein", "payein", "pao")
        offers(*listOf("free", "मुफ़्त", "muft").flatMap { free -> near.map { "$it 2 GB $free" } }.toTypedArray())
        offers("Recharge with Rs 299 and get 2 GB free!")
        none("Are you free tonight?", "get one two three four five free")
    }

    @Test
    fun `a weak word needs a second signal`() {
        val weak = listOf("use code", "offer", "sale", "deal", "ऑफ़र", "सेल", "छूट", "chhoot", "chhut")
        val signals =
            listOf(
                "10%",
                "Rs 50",
                "coupon",
                "apply now",
                "shop now",
                "buy now",
                "last day",
                "ends today",
                "today only",
                "limited period",
                "valid till Sunday",
                "अभी खरीदें",
                "आज आखिरी दिन",
                "aaj aakhri din",
            )
        offers(*weak.flatMap { word -> signals.map { "$word $it" } }.toTypedArray())
        none(*weak.map { "$it for you" }.toTypedArray())
        offers(
            "इस हफ़्ते सभी किताबों पर 30% की छूट।",
            "Kartly sale: kurtiyon par flat Rs 200 off, aaj hi order karein.",
        )
    }

    @Test
    fun `some uses of offer and sale are not offers`() {
        none(
            "Your offer letter has been emailed, salary Rs 500",
            "A job offer of Rs 500",
            "We are pleased to offer you the post of Clerk. Apply now.",
            "Sale deed is ready, fee Rs 500",
            "Your offer code is 10%",
        )
    }

    @Test
    fun `a failed or lent payment is never an offer`() {
        none(
            "Your UPI payment of Rs 500 to Bazaar Deal failed",
            "Txn of Rs 500 on card XX4821 at Deal Mart failed",
            "Aapka transaction Rs 500 card XX4821 par fail hua. Sale",
            "Your cheque of Rs 500 for sale of plot bounced",
            "Your loan is pre-approved and disbursed to a/c XX4821",
            "Loan sanctioned, card ending 4821. Get 10% off",
            "Rs 500 debit from a/c XX4821 declined. Get 10% off",
            "Cheque returned unpaid. Sale Rs 500",
            "Transfer rejected. Flat 10% off",
            "Mandate unsuccessful, 10% off",
            "भुगतान असफल, 10% off",
            "लेनदेन विफल, 10% off",
            "चेक अस्वीकार, 10% off",
            "भुगतान फेल, 10% off",
        )
        offers("Pre-approved loan, money disbursed in minutes", "Never fail to shop: 10% off")
    }

    @Test
    fun `other uses of free, offer and sale`() {
        none(
            "Feel free to get in touch",
            "Call our toll free number to get your statement",
            "We are pleased to offer you a salary of Rs 50,000",
            "We offer a full time position, apply now",
            "We offer you a seat, last day",
            "आपका ऑफ़र लेटर, वेतन Rs 500",
            "आपका ऑफर लेटर, वेतन Rs 500",
            "सेल डीड तैयार है, फ़ीस Rs 500",
            "Sale of plot for Rs 500",
            "Sale of your shares, Rs 500",
            "Toll free for 30 days",
        )
        offers("Get it free of cost", "We offer a gift, last day")
    }

    @Test
    fun `more wordings that are enough alone`() {
        offers(
            "Add caller tunes free for 30 days.",
            "free for 1 month",
            "Start your free trial",
            "50 % off today",
            "flat Rs 200 instant off",
        )
    }

    @Test
    fun `the quoted words run from the first that decides to the second`() {
        val one = requireNotNull(find("Big sale on all the winter coats at 40%"))
        assertEquals(1 to 8, one.first to one.last)
        val two = requireNotNull(find("Big sale. Shop now"))
        assertEquals(1 to 1, two.first to two.last)
    }

    @Test
    fun `a payment that did not go through is never an offer`() {
        none(
            "Your payment of Rs 500 to Deal Mart was not successful",
            "Payment of Rs 500 at Big Sale could not be processed",
            "Payment of Rs 500 at Big Sale not processed",
            "Transaction could not be completed. Sale Rs 500",
        )
    }

    @Test
    fun `an object past a comma or a sentence end changes nothing`() {
        offers(
            "Grand sale of the season, flat Rs 500 on sarees",
            "Grand sale of the season flat Rs 500 on sarees",
            "Grab this offer a day. Seat covers Rs 500",
        )
    }

    @Test
    fun `a failed recharge, bill, booking or order is never an offer`() {
        none("Aapka recharge fail ho gaya. Dobara karein, 5% cashback")
        val words =
            listOf(
                "recharge",
                "रिचार्ज",
                "bill",
                "बिल",
                "booking",
                "बुकिंग",
                "order",
                "ऑर्डर",
                "emi",
                "autopay",
                "refund",
            )
        none(*words.map { "Your $it failed. Get 10% off" }.toTypedArray())
    }

    @Test
    fun `more ways to say a payment failed`() {
        none(
            "Transaction failure on card XX4821 for Rs 500 at Deal Mart",
            "आपका ₹500 का पेमेंट फेल हो गया, सेल",
            "Your auto-pay of Rs 499 failed. 10% off",
            "Your payment of Rs 500 did not go through. Get 10% off",
            "Payment of Rs 500 didn't go through. Get 10% off",
            "Your SIP of Rs 500 for Deal Fund failed",
            "Your premium of Rs 900 for Deal Cover was dishonoured",
            "Your premium of Rs 900 for Deal Cover was dishonored",
            "Aapka Rs 500 ka payment nahi ho paya. Deal Store",
        )
        val failures =
            listOf(
                "nahi ho payi",
                "nahi ho paye",
                "नहीं हो पाया",
                "नहीं हो पाई",
                "नहीं हो पाए",
                "nahi hua",
                "नहीं हुआ",
            )
        none(*failures.map { "payment $it, 10% off" }.toTypedArray())
        none(*listOf("auto pay", "ट्रांजैक्शन", "ट्रांज़ैक्शन").map { "$it failed, 10% off" }.toTypedArray())
    }
}
