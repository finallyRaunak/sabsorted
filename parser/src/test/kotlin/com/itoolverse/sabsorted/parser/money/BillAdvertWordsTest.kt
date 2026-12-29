// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.sorting.LISTED
import com.itoolverse.sabsorted.parser.sorting.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** A bill keeps its amount when the same sentence also advertises something. */
class BillAdvertWordsTest {
    private fun read(body: String) = sorted(LISTED, body)

    private fun amounts(
        paise: Long?,
        vararg bodies: String,
    ) = bodies.forEachIndexed { at, body -> assertEquals(paise, read(body).money.amountPaise, "case $at") }

    @Test
    fun `an advert word away from the amount leaves it`() {
        amounts(79_900, "Pay Rs 799 by 15 Dec and win exciting prizes. Your bill is due.")
        amounts(79_900, "Your mobile bill of Rs 799 is due on 15 Jan. Pay now and win a scooter")
        amounts(64_900, "Your broadband bill Rs 649 is due on 5 Jan, pay via UPI to win cashback")
        amounts(64_900, "Your bill of Rs 649 is due on 5 Jan. No offer applies.")
        amounts(250_000, "EMI of Rs 2,500 due on 5 Jan for your Demo offer loan")
        amounts(50_000, "Pay your bill of Rs 500 by 5 Jan to unlock uninterrupted service")
        amounts(300_000, "Your pre-approved credit card bill of Rs 3,000 is due on 5 Jan")
        amounts(79_900, "आपका बिल रु 799 है, 5 जनवरी तक भरें और इनाम जीतें, ऑफ़र सीमित")
        amounts(79_900, "Pay Rs 799 by 15 Dec and get a free gift. Bill due")
        amounts(450_000, "Your loan account XX12 has Rs 4,500 due on 5 Jan. Apply now for a top up loan")
        amounts(210_000, "Your Gold Loan interest of Rs 2,100 is due on 5 Jan. Apply now for top up")
        amounts(450_000, "Personal Loan XX12: payment of Rs 4,500 due 5 Jan. Apply now for more")
    }

    @Test
    fun `an amount tied to an advert word is not the bill's`() {
        amounts(
            null,
            "Your bill is due on 5 Jan. Win Rs 500 today",
            "Your bill is due on 5 Jan. Unlock flat Rs 500",
            "Your bill is due on 5 Jan. Take a loan of Rs 500",
            "Your bill is due on 5 Jan. Rs 500 cashback waits",
            "Your bill is due on 5 Jan. Rs 500 off today",
            "Your bill is due on 5 Jan. Save Rs 500",
        )
    }

    @Test
    fun `nothing owed is said without a due tag`() {
        listOf(
            "आपके बिल का रु 640 भुगतान मिल गया। आपके बिल पर अब कोई बकाया नहीं रहा",
            "रु 640 मिल गए। बिल पर कोई बकाया नहीं बचा है",
            "Bill payment of Rs 640 mila. Ab koi bakaya nahi raha",
        ).forEachIndexed { at, body ->
            assertEquals(false, read(body).tags.any { it.name == "DUE" }, "case $at")
        }
    }

    @Test
    fun `money debited but not completed with nothing else named did not move`() {
        assertNull(read("Rs 500 debited from a/c XX4821 but could not be completed").money.direction)
        val recharge = read("Rs 299 debited from a/c XX4821 but your recharge could not be completed.")
        assertEquals(MoneyDirection.DEBIT, recharge.money.direction)
    }

    @Test
    fun `a figure held out by an advert is not the amount of a bill that states none`() {
        amounts(
            null,
            "Your bill is due on 5 Jan. Win a voucher of Rs 500",
            "Your bill is due on 5 Jan. Pay now and win prizes worth Rs 1,00,000",
            "Your card bill is due on 5 Jan. You have a pre-approved limit of Rs 5,00,000",
            "Your card bill is due on 5 Jan. Pre-approved personal loan for Rs 5,00,000 awaits",
            "Your bill is due on 5 Jan. Special offer: TV at Rs 9,999",
            "Your bill is due on 5 Jan. Cashback on a fridge at Rs 9,999",
        )
    }

    @Test
    fun `an owed word beside an amount keeps it, and a colon parts save from it`() {
        amounts(450_000, "Rs 4,500 loan payment is due on 5 Jan", "Pay Rs 4,500 loan instalment by 5 Jan")
        amounts(450_000, "Rs 4,500 loan kist is due on 5 Jan")
        amounts(79_900, "Please save this: Rs 799 is your bill, due on 5 Jan")
    }

    @Test
    fun `bakaya nahi before a word for paying says that it is not paid`() {
        listOf("अदा किया गया", "दिया गया", "pay hua", "भरा गया").forEachIndexed { at, verb ->
            val due = read("आपका बिल रु 1,240 बकाया नहीं $verb है, 5 जनवरी तक भरें।").dates.dueDate
            assertEquals("2027-01-05", due?.toString(), "case $at")
        }
        val receipt = read("आपके बिल पर कोई बकाया नहीं, भरोसा रखें। 5 जनवरी")
        assertEquals(null, receipt.dates.dueDate)
        assertEquals(null, read("कोई बकाया नहीं भरपूर आनंद लें 5 जनवरी").dates.dueDate)
    }

    @Test
    fun `a warning about an OTP or a PIN leaves the rupee spelling a currency marker`() {
        listOf(
            "आपके खाते XX4821 से रू 5000 डेबिट हुए। OTP/PIN किसी से साझा न करें।",
            "Rupee 5000 debited from a/c XX4821. Never share your PIN.",
            "आपके खाते XX4821 में 5000 रुपया जमा हुए। अपना पिन किसी को न बताएं।",
        ).forEachIndexed { at, body ->
            val result = read(body)
            assertEquals(500_000, result.money.amountPaise, "case $at")
            assertEquals(true, result.money.direction != null, "case $at")
            assertEquals(0, result.codes.codes.size, "case $at")
        }
    }

    @Test
    fun `a figure to pay stays the bill's beside advert words`() {
        amounts(79_900, "To win cashback, pay Rs 799 before 5 Jan. Bill due")
        amounts(500_000, "Card XX1111: after cashback, total outstanding Rs 5,000. Due date 5 Jan")
        amounts(79_900, "Offer applied, net amount Rs 799. Bill due date 5 Jan")
        amounts(79_900, "Win a prize: amount Rs 799. Bill due date 5 Jan")
    }

    @Test
    fun `Hindi and Hinglish advert words keep a figure off a bill that states none`() {
        amounts(
            null,
            "आपका बिल 5 जनवरी को देय है। इनाम में ₹500 जीतें",
            "आपका बिल 5 जनवरी को देय है। ऑफ़र: टीवी ₹9,999 में",
            "आपका बिल 5 जनवरी को देय है। ₹500 का इनाम",
            "Aapka bill 5 Jan ko due hai. Rs 500 jeeto",
            "Aapka bill 5 Jan ko due hai. Inaam mein Rs 500",
            "Aapka bill 5 Jan ko due hai. Rs 500 jeetein",
        )
    }

    @Test
    fun `more ways to say money moved hold beside a warning`() {
        listOf(
            "आपके खाते XX4821 से रू 5000 कट गए।",
            "आपके खाते XX4821 से रू 5000 डेबिट कर दिए गए।",
            "Rupee 5000 paid from a/c XX4821.",
            "Rupee 5000 has been debited from a/c XX4821.",
            "Rupee 5000 have been debited from a/c XX4821.",
        ).forEachIndexed { at, body ->
            val money = read("$body Never share your PIN or OTP.").money
            assertEquals(500_000, money.amountPaise, "case $at")
            assertEquals(MoneyDirection.DEBIT, money.direction, "case $at")
        }
    }
}
