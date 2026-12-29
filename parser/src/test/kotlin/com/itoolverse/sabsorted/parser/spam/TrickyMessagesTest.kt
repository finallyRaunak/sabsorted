// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Made-up ordinary messages that share much of a scam's wording. None may match a pattern. */
class TrickyMessagesTest {
    @Test
    fun `no tricky ordinary message matches a pattern`() {
        val hit = TRICKY.filter { (_, body) -> patternOf(body) != null }.map { it.first }
        assertEquals(emptyList<String>(), hit)
    }

    private companion object {
        val TRICKY =
            listOf(
                "T12" to
                    "You won the auction for the old scooter at Rs 9000. Claim it from the garage. " +
                    "${phoneSender(n = 600)}",
                "T24" to
                    "Broker here: 2 BHK flat available for rent Rs 18000, booking open. " +
                    "${phoneSender(n = 601)}",
                "T35" to
                    "आपका गैस कनेक्शन और बिजली बिल बकाया है, मकान मालिक ने कहा लाइन कट जाएगी। " +
                    "${phoneSender(n = 602)}",
                "T37" to
                    "घर बैठे पापड़ बनाने का काम है, रोज़ ₹300 कमाओ, महिला मंडल ${phoneSender(n = 603)}",
                "T38" to
                    "प्लॉट की बुकिंग शुरू, मंदिर भंडारे का पंडाल प्लॉट नंबर 5 पर, ₹11 का सहयोग दें " +
                    "${phoneSender(n = 604)}",
                "T41" to
                    "Landlord: if rent is not paid your electricity will be disconnected. " +
                    "${phoneSender(n = 605)}",
                "T46" to
                    "Daily collection agent: you can earn interest Rs 50 per day on Rs 10000 deposit. " +
                    "${phoneSender(n = 606)}",
                "y1" to
                    "अगर आपका कार्ड खो गया हो तो ब्लॉक करवाएं, ${phoneSender(n = 607)}",
                "y2" to
                    "Aapka ATM card kho gaya ho to block karwa lijiye, ${phoneSender(n = 608)}",
                "y3" to
                    "Aapka card kho gaya ho toh block ho sakta hai, ${phoneSender(n = 609)}",
                "x1" to
                    "Your account is not currently blocked. Call ${phoneSender(n = 610)}",
                "x2" to
                    "Your account is not going to be blocked, relax. Call ${phoneSender(n = 611)}",
                "x3" to
                    "कृपया आपका कार्ड ब्लॉक करवा लें, ${phoneSender(n = 612)}",
            )
    }
}
