// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Scam wording in Hindi and Hinglish, and the ordinary talk that shares its words. */
class HindiScamWordingTest {
    private val call = "Call ${phoneSender(n = 1)}"
    private val link = "nila-kyc.example/a"

    @Test
    fun `an account threat is read in every spelling`() {
        matches(
            SpamFinding.ACCOUNT_THREAT,
            "Apka account block ho jayega. $link",
            "Aapke khate ko band kar diya jayega. $link",
            "आपके खाते को ब्लॉक कर दिया जाएगा। $link",
            "आपका वॉलेट बंद हो जाएगा। $link",
            "Your net banking will be blocked today. $link",
            "Aapka netbanking aaj band ho jayega. $link",
            "आपका नेट बैंकिंग बंद हो जाएगा। $link",
            // Money owed and a link is still a threat.
            "Aapka account band ho jayega, KYC baaki hai. $call",
        )
    }

    @Test
    fun `a shop's ledger is no account threat`() {
        noMatch(
            "आपका खाता बंद कर रहा हूँ, हिसाब भेज दिया है। $call",
            "Aapka khata band ho jayega, 500 baaki hai. $call",
            "Aapka account band ho jayega, update baaki hai nila.example/a",
            "Aapke khate mein kuch nahi, band karo. $call",
            "Aapke banking exam ka form band ho jayega. $call",
        )
    }

    @Test
    fun `light counts only as the reader's supply`() {
        matches(
            SpamFinding.POWER_CUT,
            "Aapki light aaj raat kat jayegi, bill update nahi hua. $call",
            "Dear customer your light cut ho jayegi tonight, previous month bill not updated. $call",
            "आपकी लाइट आज रात कट जाएगी, बिल जमा नहीं है। $call",
        )
        noMatch(
            "Your light bag was not paid for, it will be cut from today's list. $call",
            "Aapki gali mein light cut hogi, line ka kaam hai, bill baaki wale aaj dekhein. $call",
            "आपकी लाइट आज कट जाएगी, लाइन का काम है, बकाया नहीं। $call",
        )
    }

    @Test
    fun `a winner and an amount without a rupee sign are a prize claim`() {
        matches(
            SpamFinding.PRIZE,
            "You are the winner of 25 lakh. Claim now $link",
            "आप विजेता हैं, 25 लाख क्लेम करें $link",
        )
        noMatch(
            "You are the winner of 25 points. Claim at the desk $link",
            "Our lakh bangles winner photo $link",
            "आप विजेता हैं, ₹5000 क्लेम करें $call",
            "लकी ड्रॉ में गुप्ता जी ने ₹5000 जीते $link",
            "Lucky draw winner! 2 crore. $link",
            "You are the winner of the school quiz, claim Rs 1500. $link",
        )
    }

    @Test
    fun `daily money for nothing is read with get too`() {
        matches(
            SpamFinding.EASY_MONEY,
            "Part time: get Rs 3000 per day from your phone. Msg ${phoneSender(n = 2)}",
        )
        noMatch(
            "You will get Rs 3000 per day for the painting job. $call",
            "Room rent: we get Rs 2500 per day in season. $call",
            "Get Rs 800 per day for the helper job. $call",
            "Get Rs 3000 per day from your phone. $call",
            "Part time: get Rs 3000 per day from your phone. $call",
        )
    }

    @Test
    fun `apply karo counts only from somebody who offers the loan`() {
        matches(SpamFinding.LOANS_OR_CARDS, "Instant loan chahiye to apply karo $link")
        noMatch(
            "Instant loan wale bolte hain apply karo $link",
            "Instant loan chahiye to apply karo $call",
        )
    }

    @Test
    fun `a panchayat, and family in Hindi, stop a pattern`() {
        val threat = "आपका खाता बंद हो जाएगा। $link"
        matches(SpamFinding.ACCOUNT_THREAT, threat)
        listOf("पंचायत", "panchayat", "सोसाइटी", "दुकान", "भैया", "बेटी", "हम", "हमें").forEach {
            assertEquals(null, patternOf("$threat $it"), it)
        }
    }

    @Test
    fun `a secret asked for in Devanagari is warned of`() {
        val asked = setOf(Warning.SENDER_MISMATCH)
        assertEquals(asked, warningsOf("प्रिय ग्राहक, अपना ओटीपी भेजें।"))
        assertEquals(asked, warningsOf("प्रिय ग्राहक, अपना पिन बताएं।"))
        assertEquals(emptySet<Warning>(), warningsOf("प्रिय ग्राहक, अपना पिन कोड भेजें।"))
        assertEquals(emptySet<Warning>(), warningsOf("प्रिय ग्राहक, ओटीपी किसी को न बताएं।"))
    }
}
