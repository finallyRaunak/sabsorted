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
    private val link2 = "nila.example/a"

    @Test
    fun `an added spelling of an account threat needs both a KYC word and a link`() {
        matches(
            SpamFinding.ACCOUNT_THREAT,
            "Apka account block ho jayega, KYC karein $link",
            "Aapke khate ko band kar diya jayega, KYC update karein $link",
            "आपके खाते को ब्लॉक कर दिया जाएगा, केवाईसी करें $link",
            "आपका वॉलेट बंद हो जाएगा, केवाईसी करें $link",
            "Your net banking will be blocked today, update KYC $link",
            "Aapka netbanking aaj band ho jayega, KYC karein $link",
            "आपका नेट बैंकिंग बंद हो जाएगा, केवाईसी करें $link",
        )
        noMatch(
            "आपका अकाउंट बंद हो जाएगा, केवाईसी के लिए फोटो लेकर आएं। CSC केंद्र $call",
            "Aapka khata band kar diya jayega agar KYC nahi karaya, CSP centre $call",
            "Aapke khate band ho jayenge, KYC ke liye bank aaiye $call",
            "Apka khata band ho jayega, photo yahan bhejein $link2",
            "आपका वॉलेट बंद हो जाएगा। $link2",
            "Your net banking will be blocked today. $link2",
        )
    }

    @Test
    fun `what was read before the added spellings is read still`() {
        matches(
            SpamFinding.ACCOUNT_THREAT,
            "आपका बैंक खाता आज रात बंद कर दिया जाएगा। तुरंत कॉल करें $call",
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
    fun `the added words for a light that is cut are not read`() {
        noMatch(
            "Aapki light aaj raat kat jayegi, bill update nahi hua. $call",
            "Apki light aaj raat kat jayegi, line repair hai. Lineman $call",
            "Aapke building ki light cut ho jayegi aaj raat, bakaya wale bhar dein. $call",
            "Apke yahan bijli katega 5 pm, jama nahin kiya to. Padosi $call",
            "आपके इलाके में आज रात बिजली कट हो जाएगी, बकाया वालों की। $call",
        )
    }

    @Test
    fun `a sum in lakh with no rupee sign is no prize`() {
        noMatch(
            "You are the winner of 25 lakh. Claim now $link2",
            "आप विजेता हैं, 25 लाख क्लेम करें $link2",
            "Lucky draw winner announced at Navratri, prize 1 lakh, claim from committee stall $call",
        )
    }

    @Test
    fun `a daily sum to get is no easy money`() {
        noMatch(
            "Part time: get Rs 3000 per day from your phone. Msg ${phoneSender(n = 2)}",
            "Part time tuition, get Rs 2000 per day. WhatsApp ${phoneSender(n = 2)}",
            "Part time drivers get Rs 2500 per day for wedding season. WhatsApp ${phoneSender(n = 2)}",
            "घर बैठे टिफ़िन लें, message करें, get ₹2000 per day off on bulk $call",
        )
    }

    @Test
    fun `a Hindi card game needs money or a link beside its bonus`() {
        matches(
            SpamFinding.BETTING,
            "तीन पत्ती खेलें, ₹100 बोनस, join करें $call",
            "तीन पत्ती खेलें, बोनस पाएं, join करें $link2",
        )
        noMatch("तीन पत्ती रात, बोनस मिठाई, join karo $call")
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
