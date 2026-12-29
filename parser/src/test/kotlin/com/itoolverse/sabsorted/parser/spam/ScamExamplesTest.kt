// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Made-up scams: which of them the patterns catch. */
class ScamExamplesTest {
    @Test
    fun `every scam is caught except the listed ones`() {
        val missed = SCAMS.filter { (_, body) -> patternOf(body) == null }.map { it.first }
        assertEquals(MISSED.sorted(), missed.sorted())
    }

    private companion object {
        val SCAMS =
            listOf(
                "s01" to
                    "Your account will be blocked today. Update KYC now https://nila-kyc.example/u",
                "s02" to
                    "Dear customer your KYC has expired, your account is suspended. Call " +
                    "${phoneSender(n = 323)}",
                "s03" to
                    "Your SBI YONO account has been blocked, update PAN https://pan.example/y",
                "s04" to
                    "Dear user your SIM KYC will expire within 24 hrs. Call ${phoneSender(n = 324)}",
                "s05" to
                    "आपका खाता बंद कर दिया जाएगा, KYC अपडेट करें https://kyc.example/h",
                "s06" to
                    "आपका सिम ब्लॉक हो जाएगा, तुरंत कॉल करें ${phoneSender(n = 325)}",
                "s07" to
                    "Aapka account band ho jayega aaj, turant KYC karein https://kyc.example/g",
                "s08" to
                    "Aapka bank khata block ho jayega ${phoneSender(n = 326)}",
                "s09" to
                    "Your net banking will be blocked today. Click https://nb.example/1",
                "s10" to
                    "Your debit card has been temporarily blocked. Call ${phoneSender(n = 327)}",
                "s11" to
                    "Dear consumer your electricity power will be disconnected tonight at 9.30 pm because " +
                    "your previous month bill was not updated. Contact officer ${phoneSender(n = 328)}",
                "s12" to
                    "Bijli bill jama nahi hai, aaj raat connection kat jayega. Call ${phoneSender(n = 329)}",
                "s13" to
                    "प्रिय उपभोक्ता, आपका बिजली कनेक्शन आज रात काट दिया जाएगा क्योंकि पिछला बिल अपडेट नहीं " +
                    "है। ${phoneSender(n = 330)}",
                "s14" to
                    "Your light will be cut tonight, bill not updated. Call ${phoneSender(n = 331)}",
                "s15" to
                    "Congratulations! You have won Rs 25,00,000 in KBC lottery. Claim https://kbc.example/c",
                "s16" to
                    "Your mobile number has won a lucky draw of 25 lakh. Contact ${phoneSender(n = 332)} to " +
                    "claim",
                "s17" to
                    "आपने 25 लाख की लॉटरी जीती है, क्लेम करें ${phoneSender(n = 333)}",
                "s18" to
                    "Congrats you are winner of Rs 50000 gift. Claim now https://gift.example/w",
                "s19" to
                    "Earn Rs 5000 daily from home. WhatsApp https://wa.example/j",
                "s20" to
                    "Part time job: like YouTube videos, get Rs 3000 per day. Msg ${phoneSender(n = 334)}",
                "s21" to
                    "घर बैठे रोज़ 2000 रुपये कमाएँ। संपर्क ${phoneSender(n = 335)}",
                "s22" to
                    "Ghar baithe kamaye Rs 1500 daily, call ${phoneSender(n = 336)}",
                "s23" to
                    "You can earn Rs 8000 a day, work from home, join https://job.example/e",
                "s24" to
                    "Download the bank app to update KYC https://apk.example/NilaBank.apk",
                "s25" to
                    "Your wedding invitation https://inv.example/card.apk?id=4",
                "s26" to
                    "Play Rummy & get Rs 10,000 welcome bonus https://rummy.example/p",
                "s27" to
                    "Teen Patti real cash! Win Rs 1 lakh https://tp.example/w",
                "s28" to
                    "सट्टा किंग, बोनस पाएं ${phoneSender(n = 337)}",
                "s29" to
                    "Instant loan up to Rs 5 lakh, no documents. Apply now https://loan.example/a",
                "s30" to
                    "Pre-approved Personal Loan of Rs 3,00,000 waiting for you https://loan.example/b",
                "s31" to
                    "तुरंत लोन 2 लाख तक, अभी अप्लाई करें ${phoneSender(n = 338)}",
                "s32" to
                    "2 BHK flats for sale near metro, starting Rs 35 lakh. Call ${phoneSender(n = 339)}",
                "s33" to
                    "Booking open! Villa plots from ₹12 Lac onwards https://plots.example/v",
                "s34" to
                    "प्लॉट बुकिंग शुरू, कीमत 5 लाख से। ${phoneSender(n = 340)}",
                "s35" to
                    "Plot booking chalu hai sirf 4.5 lakh, call ${phoneSender(n = 341)}",
                "s36" to
                    "Your A/c XX1234 will be frozen today. Verify PAN at https://v.example/p",
                "s37" to
                    "Your account is going to be blocked. Call ${phoneSender(n = 342)}",
                "s38" to
                    "Your YONO account blocked today please update your PAN card link https://y.example/p",
                "d1" to
                    "Your electricity bill is not paid, disconnection tonight. Call ${phoneSender(n = 343)}",
                "d2" to
                    "Electricity bill not updated, power will be cut tonight. Call ${phoneSender(n = 344)}",
                "d3" to
                    "Your power bill not paid disconnected tonight ${phoneSender(n = 345)}",
                "d4" to
                    "Your account KYC not updated, blocked today https://k.example/u",
                "d5" to
                    "Your account is not verified and blocked. Call ${phoneSender(n = 346)}",
                "d6" to
                    "Your PAN is not linked. Your account not KYC blocked. Call ${phoneSender(n = 347)}",
                "d7" to
                    "आपका खाता बंद कर दिया जाएगा नहीं तो अपडेट करें https://k.example/h",
                "d8" to
                    "Aapka account block ho jayega, nahi toh KYC karein ${phoneSender(n = 348)}",
                "d9" to
                    "Your account will be blocked. Not done KYC? Call ${phoneSender(n = 349)}",
                "d10" to
                    "If you do not update, your account will be blocked. Call ${phoneSender(n = 350)}",
                "d11" to
                    "Your account has not been blocked. Call ${phoneSender(n = 351)}",
                "d12" to
                    "Your account is blocked नहीं तो call ${phoneSender(n = 352)}",
                "e1" to
                    "We are hiring! Earn Rs 5000 daily from home, call ${phoneSender(n = 353)}",
                "e2" to
                    "We offer you part time work, earn Rs 3000 per day, call ${phoneSender(n = 354)}",
                "e3" to
                    "Hello, I am HR Priya. You can earn Rs 8000 daily. https://j.example/a",
            )

        // Missed on purpose or never covered: no action word, a link alone, two sentences, a question,
        // a denial, a person speaking, or words that no pattern lists.
        val MISSED =
            listOf(
                "s09",
                "s14",
                "s16",
                "s17",
                "s20",
                "s34",
                "s35",
                "s27",
                "s28",
                "s30",
                "s33",
                "d9",
                "d11",
                "e2",
                "e3",
            )
    }
}
