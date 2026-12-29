// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.MessageText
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
}
