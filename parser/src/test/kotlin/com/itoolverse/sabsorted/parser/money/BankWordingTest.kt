// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection.CREDIT
import com.itoolverse.sabsorted.parser.MoneyDirection.DEBIT
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BankWordingTest {
    private val friend = SenderKind.PHONE_NUMBER

    @Test
    fun `wider debit words move money out`() {
        moves(
            DEBIT,
            "ATM withdrawal of Rs 500 a/c XX4821",
            "ATM WDL Rs 500 a/c XX4821",
            "Purchase of Rs 500 on card XX4821",
            "A purchase for Rs 500 by card",
            "Rs 500 was taken out on your card",
            "we have taken Rs 500 from your a/c",
            "Money out: Rs 500 a/c XX4821",
            "your card gave out Rs 500",
            "your UPI transfer of Rs 500 went through",
            "Thank you for using Kite Card ending 5521 for INR 649.00",
            "Txn of Rs 500 on card XX4821",
            "Transaction of Rs 500 on card XX4821",
            "card 1256 use hua, Rs 320",
            "card se Rs 500 ka kharch hua",
            "card se Rs 500 ka kharcha hua",
            "कार्ड से ₹500 का खर्च",
            "ATM se Rs 500 cash nikla",
            "खाते से ₹500 निकले",
            "a/c se Rs 500 transfer hua",
            "UPI se Rs 500 transfer ho gaye",
            "खाते से ₹500 ट्रांसफर हुए",
            "खाते से ₹500 ट्रांसफर हो गए",
        )
    }

    @Test
    fun `wider credit words move money in`() {
        moves(
            CREDIT,
            "Money in: Rs 500 to a/c XX4821",
            "Rs 500 landed in your a/c",
            "aapke khaate me Rs 500 aa gaye hain",
            "आपके खाते में ₹500 आ गए",
        )
        still("Rs 500 aa gaye, khaata XX4821", "aapke ghar me Rs 500 aa gaye. Account dekho")
    }

    @Test
    fun `the wider words need what every movement needs`() {
        still("Purchase of Rs 500", "Purchase of items on card", "Money out: Rs 500")
        still(
            "Rs 500 will be taken out of your card",
            "Txn of Rs 500 on card failed",
            "card se Rs 500 ka kharch karein",
        )
    }

    @Test
    fun `some words count only in their place`() {
        still(
            "Money in your card: Rs 500",
            "Rs 500 money out of a/c",
            "Rs 500 off on purchase of Rs 2000 with your card",
            "Rs 500 on every purchase of Rs 2000 by card",
            "On your next purchase of Rs 500 use card",
            "First purchase for Rs 500 on card",
            "Minimum purchase of Rs 500 on card",
            "Card purchase Rs 500",
            "Withdrawal limit raised to Rs 50,000 for your card",
            "Cash withdrawal charges of Rs 21 apply from 1 Jan for your card",
            "Withdrawal charge Rs 21 on card",
            "ATM WDL fee Rs 21 on card",
            "Rs 500 taken from our shelf, pay by card",
            "Your card application went through, fee Rs 500",
            "Using your card ending 5521 costs Rs 500",
            "Using your card for Rs 500 gets you 10% more",
            "Using your card for Rs 500, get a gift",
            "Using your card for Rs 500 is on offer",
            "Using your card for Rs 500 earns cashback",
            "Using your card for Rs 500 off",
            "Using one two three four five card for Rs 500",
            "card use hua to Rs 500 cashback",
            "data use hua Rs 500, bank dekho",
        )
    }

    @Test
    fun `a person's spending or sending in passing is not an account movement`() {
        val bodies =
            arrayOf(
                "card se Rs 500 ka kharch hua",
                "card se Rs 500 ka kharcha hua",
                "कार्ड से ₹500 का खर्च",
                "aapke khaate me Rs 500 aa gaye",
                "आपके खाते में ₹500 आ गए",
                "ATM se Rs 500 cash nikla",
                "खाते से ₹500 निकले",
                "a/c se Rs 500 transfer hua",
                "UPI se Rs 500 transfer ho gaye",
                "खाते से ₹500 ट्रांसफर हुए",
                "your UPI transfer of Rs 500 went through",
            )
        still(*bodies, sender = friend)
        still("transfer Rs 500 to my account", sender = friend)
        assertTrue(bodies.all { hasMovementWording(MessageText.of(it)) })
    }

    @Test
    fun `dr, cr and wdl before an amount without a marker are read`() {
        moves(DEBIT, "AC 0032 DR 7,80,000.00", "UPI DR 36.00 AC 0032", "ATM WDL 10,000.00 AC 0032")
        moves(CREDIT, "AC 0032 CR 2,50,00,000.00")
        still("Dr 10.30 at the bank", "Dr 10.30, bring your card", "AC service 500.00 paid")
        assertEquals(3_600L, amountOf("UPI DR 36.00 AC 0032"))
    }

    @Test
    fun `someone else who sent money makes it a credit only to the reader's account`() {
        moves(
            CREDIT,
            "Aapke khaate me Imran ne Rs 500 bheje",
            "Imran ne aapke account me Rs 500 bheje",
            "आशा ने आपके खाते में ₹500 भेजे",
        )
        still("Imran ne 500 rs UPI se bheje the", "Imran ne UPI se ghar ke liye Rs 500 bheje")
        moves(DEBIT, "khaate se Rs 500 aap ne bheje", "आप ने खाते से ₹500 भेजे")
        assertTrue(hasMovementWording(MessageText.of("Imran ne 500 rs UPI se bheje the")))
    }

    @Test
    fun `the amount comes from the movement word's own sentence first`() {
        assertEquals(90_000L, amountOf("Cashback Rs 50. Spent Rs 900 on card XX4821"))
        assertEquals(50_000L, amountOf("Card XX4821: fee Rs 10. Debited Rs 500"))
        assertEquals(50_000L, amountOf("Rs 500. Debited from a/c XX4821"))
    }

    @Test
    fun `ending names an account only before three digits or more`() {
        moves(DEBIT, "Rs 500 debited, ending 482")
        still("Rs 500 paid for the week ending 12", "Rs 500 paid, offer ending 5 Jan")
    }

    @Test
    fun `a credit limit or score is not a movement word`() {
        still("क्रेडिट लिमिट ₹500 कार्ड", "क्रेडिट स्कोर देखें, ₹500 कार्ड")
    }
}
