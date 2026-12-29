// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.sorting.LISTED
import com.itoolverse.sabsorted.parser.sorting.PHONE
import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

class CorrectedReadingTest {
    private fun read(body: String) = sorted(LISTED, body)

    private val fifth = LocalDate.parse("2027-01-05")

    private fun each(
        vararg bodies: String,
        check: (String, String) -> Unit,
    ) = bodies.forEachIndexed { at, body -> check("case $at", body) }

    @Test
    fun `a line that begins with To and asks for something names no payee`() {
        each(
            "To Opt Out. Call 1800 000 0000",
            "To Convert EMI. SMS EMI to 56000",
            "To Freeze. SMS FREEZE to 56000",
            "To Hotlist. SMS HOT to 56000",
            "To Modify. Click nila.example",
            "To Opt-out. SMS STOP to 56000",
            "To Switch Off UPI. Click nila.example",
            "To Convert. Visit nila.example",
        ) { case, footer -> assertNull(read("Rs 500 debited from a/c XX4821\n$footer").money.payee, case) }
        val at = read("Rs 500 spent on card XX1111\nAt DEMO MART. Click here for offers")
        assertEquals("DEMO MART", at.money.payee)
    }

    @Test
    fun `an unpaid bill is not denied by the word after bakaya`() {
        each(
            "आपका बिल रु 1,240 बकाया नहीं भरने पर 5 जनवरी से कनेक्शन बंद होगा।",
            "बिजली बिल रु 1,240 बकाया नहीं चुकाया गया है। 5 जनवरी से पहले भरें।",
            "आपके खाते पर ₹1,240 का बिल बकाया नहीं भरा गया है, 5 जनवरी तक भरें।",
        ) { case, body -> assertEquals(fifth, read(body).dates.dueDate, case) }
        each(
            "आपका बिजली बिल रु 1,240 बकाया नहीं है। 5 जनवरी को मिलेंगे।",
            "Bill Rs 1,240 bakaya nahi hai. 5 Jan ko milenge.",
            "आपके बिजली बिल पर कोई बकाया नहीं। 5 जनवरी",
        ) { case, body -> assertNull(read(body).dates.dueDate, case) }
    }

    @Test
    fun `a loan advert is no bill`() {
        each(
            "Clear your credit card dues with a personal loan of Rs 2,00,000. Apply now",
            "Your card bill is due. Pre-approved loan of Rs 5,00,000 is waiting. Apply now",
            "Your card bill is due. Need funds? Take Rs 5,00,000 instantly. Apply now",
            "Pay your card dues on time and unlock Rs 3,00,000 loan. Apply now",
            "Get a loan with easy EMI, no payment due for 90 days on your Rs 5,00,000. Apply now",
            "Is your loan EMI due pinching? Get Rs 1,00,000 top up. Apply now",
        ) { case, body -> assertNotEquals(Category.MONEY, sorted(SERVICE, body).category, case) }
        assertEquals(Category.MONEY, sorted(SERVICE, "Your card bill of Rs 500 is due. Apply now").category)
        assertEquals(200_000, read("Your loan EMI of Rs 2,000 is due on 5 Jan. Apply now").money.amountPaise)
    }

    @Test
    fun `a failed auto-debit moves nothing in any of the three languages`() {
        each(
            "Auto-debit of Rs 500 from a/c XX4821 failed.",
            "खाते XX4821 से ₹500 का ऑटो-डेबिट विफल रहा।",
            "a/c XX4821 se Rs 500 ka auto-debit fail ho gaya.",
            "Auto-debit failed, Rs 590 debited from a/c XX4821.",
            "ऑटो-डेबिट विफल, ₹590 खाते XX4821 से डेबिट।",
            "Auto-debit fail ho gaya, Rs 590 a/c XX4821 se debit hua.",
            "Autopay failed, Rs 500 debited amount will be credited back to a/c XX4821.",
            "Rs 500 debited from a/c XX4821 but transaction was not done. Call us.",
        ) { case, body -> assertNull(read(body).money.direction, case) }
        each(
            "Your EMI auto-debit of Rs 500 failed.",
            "आपका ₹500 का EMI ऑटो-डेबिट विफल रहा।",
            "Aapka EMI auto-debit Rs 500 fail ho gaya.",
        ) { case, body -> assertEquals(Category.MONEY, sorted(SERVICE, body).category, case) }
        each(
            "Auto-debit failed, Rs 590 debited from a/c XX4821 as charges.",
            "Rs 299 debited from a/c XX4821 but your recharge could not be completed.",
            "Rs 299 debited from a/c XX4821 but your order could not be placed.",
        ) { case, body -> assertEquals(MoneyDirection.DEBIT, read(body).money.direction, case) }
    }

    @Test
    fun `late fee left out and a request to deposit keep the amount`() {
        each(
            "Your bill is due on 5 Jan. Amount without late fee Rs 1,240, with late fee Rs 1,290.",
            "Electricity bill due 5 Jan. Payable without late fee: Rs 1,240.",
            "Electricity bill due 5 Jan. Payable excluding late fee Rs 1,240.",
        ) { case, body -> assertEquals(124_000, read(body).money.amountPaise, case) }
        each(
            "Deposit Rs 4,500 before the due date 5 Jan towards your EMI.",
            "Your school fee is due on 5 Jan. Kindly deposit Rs 4,500.",
            "Your school fee is due on 5 Jan. Deposit Rs 4,500 at the counter.",
        ) { case, body -> assertEquals(450_000, read(body).money.amountPaise, case) }
    }

    @Test
    fun `a finished recharge is no bill however it is said`() {
        each(
            "Recharge of Rs 299 done on your number. Plan validity ends on 24 Jan.",
            "Your Rs 299 plan is activated. Validity ends on 24 Jan.",
            "Recharge of Rs 299 is complete. Validity ends on 24 Jan.",
            "Rs 299 ka recharge safal raha. Plan validity ends 24 Jan.",
            "Rs 299 का रिचार्ज सफल रहा। Plan validity ends on 24 Jan.",
        ) { case, body -> assertNull(read(body).dates.dueDate, case) }
    }

    @Test
    fun `a friend's words and a travel line are no bill`() {
        assertEquals(Category.PEOPLE, sorted(PHONE, "Tera Rs 500 bill ka bakaya hai").category)
        assertNotEquals(Category.MONEY, sorted(SERVICE, "Pay before you fly! Seat plan from Rs 500.").category)
    }

    @Test
    fun `today does not date what ends some days ahead`() {
        val body = "Aapka DTH plan 2 din mein khatam hone wala hai. Aaj hi Rs 350 ka recharge karein."
        assertNull(read(body).dates.dueDate)
    }

    @Test
    fun `rupay is rupees only beside money words`() {
        assertNull(read("Ticket 3812 rupay nahi").money.amountPaise)
        assertEquals(50_000, read("Aapke wallet me 500 rupay cashback").money.amountPaise)
    }
}
