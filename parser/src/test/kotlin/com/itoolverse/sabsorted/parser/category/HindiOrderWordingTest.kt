// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Orders, deliveries, trips, refunds and offers as they are worded in Hindi and Hinglish. */
class HindiOrderWordingTest {
    private val business = SenderKind.BUSINESS_HEADER
    private val person = SenderKind.PHONE_NUMBER

    private fun delivery(
        body: String,
        sender: SenderKind = business,
    ) = findDelivery(MessageText.of(body), sender) != null

    private fun order(
        body: String,
        sender: SenderKind = business,
    ) = findOrder(MessageText.of(body), sender) != null

    private fun travel(body: String) = findTravel(MessageText.of(body), business) != null

    private fun refund(body: String) = findRefund(MessageText.of(body), null, business) != null

    private fun offer(body: String) = findOffer(MessageText.of(body)) != null

    // Each case is named by its number, so that no message shows in a failure.
    private fun all(
        expected: Boolean,
        found: (String) -> Boolean,
        vararg bodies: String,
    ) = assertEquals(emptyList<Int>(), bodies.indices.filter { found(bodies[it]) != expected })

    @Test
    fun `a parcel that has come, or is packed and sent, is news of an order`() {
        all(
            true,
            ::delivery,
            "Aapka parcel aaya hai.",
            "Apka parcel aa gaya hai.",
            "आपका पार्सल आया है।",
            "Aapka courier aaya hai, gate par.",
            "Aapka order dispatch ho gaya hai.",
            "आपका ऑर्डर डिस्पैच कर दिया गया है।",
            "Delivery agent for your order is Ravi.",
            "आपके ऑर्डर का डिलीवरी बॉय रवि है।",
            "We tried to deliver your parcel today and sent an SMS.",
        )
        all(
            true,
            ::order,
            "Aapka order pack ho gaya hai.",
            "आपका ऑर्डर पैक हो गया है।",
            "आपका अपॉइंटमेंट तय हो गया है।",
            "Order place nahi ho paya.",
            "Your laundry order ready hai.",
            "Your order is ready.",
            "आपका ऑर्डर तैयार है।",
            "Your lab report is ready.",
            "Return pickup scheduled है।",
            "Return pickup has been scheduled.",
        )
        all(true, { delivery(it, person) }, "Gas Agency: गैस सिलेंडर आज डिलीवर होगा।")
    }

    @Test
    fun `the same words elsewhere are no order`() {
        all(
            false,
            ::delivery,
            "Join our team as a delivery partner and earn.",
            "We could not deliver your email.",
            "Your message about the order could not be delivered.",
        )
        all(
            false,
            ::order,
            "Get ready for the sale, order today.",
            "Your credit score report is ready.",
            "Are you ready to order?",
            "We offer free return pickup.",
        )
        // A friend's parcel and a friend's report stay a friend's.
        all(false, { delivery(it, person) }, "Mera parcel aa gaya, thanks.", "पापा का पार्सल आ गया।")
        all(false, { order(it, person) }, "My lab report is ready.")
    }

    @Test
    fun `a trip that moves or is called off is travel`() {
        all(
            true,
            ::travel,
            "The flight is rescheduled to 21:15.",
            "आपकी ट्रेन रद्द है।",
            "Aapki flight cancel ho gayi.",
            "आपकी फ़्लाइट में देरी है।",
            "Train 09999 delay se chalegi.",
        )
    }

    @Test
    fun `a train is a verb only before its pupils, or after we or I with no number after`() {
        all(
            true,
            ::travel,
            "We regret to inform you train 12951 has been cancelled.",
            "This is to inform you train 12951 is delayed.",
            "Due to train cancellation, your ticket amount will be returned.",
            "Kindly note that due to train delay your boarding time has changed.",
            "Changes to train 12951: departure delayed by 2 hours.",
            "Passengers booked to train 12951: platform changed to 4.",
            "Due to cancellation of the train, your ticket amount will be refunded.",
            "Sorry for the delayed train, your boarding time is now 18:40.",
            "Platform changed for your train, our staff will assist boarding.",
        )
        all(
            false,
            ::travel,
            "Train your staff online. Cancel anytime.",
            "Train our team, cancel anytime.",
            "Train staff online. Cancel anytime.",
            "We train you. Cancel anytime.",
            "I train daily, seats are limited.",
        )
    }

    @Test
    fun `money coming back is told in any spelling, and a promise of it is not one`() {
        all(true, ::refund, "Rs 90 paisa vapas jama.", "₹90 पैसा वापस जमा।", "Rs 90 paise vapas ho gaya.")
        all(false, ::refund, "पसंद न आए तो पैसा वापस गारंटी, सिर्फ़ ₹499।", "Paise wapas guarantee, sirf Rs 499.")
    }

    @Test
    fun `offers are worded in Devanagari too`() {
        all(
            true,
            ::offer,
            "सभी जूतों पर डिस्काउंट।",
            "फ्री गिफ़्ट पाएं।",
            "डील: सिर्फ़ ₹99।",
            "Sale, sirf Rs 99, abhi khareedein.",
        )
        all(false, ::offer, "Deal pakki karte hain.", "कल डील करेंगे।", "आपका कूपन तैयार है।")
    }

    @Test
    fun `an order or payment that failed is no offer`() {
        all(
            false,
            ::offer,
            "Your order could not be placed. Get 10% off next time.",
            "Your payment was not done. 5% cashback on retry.",
            "Aapka order place nahin ho paya, 10% off agli baar.",
            "आपका भुगतान नहीं हो सका, 5% कैशबैक।",
        )
    }

    @Test
    fun `an added word alone, or in its other sense, claims nothing`() {
        all(false, ::refund, "Jama Masjid ke paas Rs 90 wala stall.")
        all(false, ::travel, "Cancel your plan any time, no delay.", "Radd karo ya rakho.")
        all(false, ::order, "Order a 3 pack and pay less.", "Order from your place or ours.")
        all(false, { delivery(it, person) }, "Cylinder rakh ke aana.", "Order aa gaya kya boss ka?")
    }
}
