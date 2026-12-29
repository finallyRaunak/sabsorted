// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.MoneyDirection.CREDIT
import com.itoolverse.sabsorted.parser.MoneyDirection.DEBIT
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MovementFinderTest {
    private fun find(
        body: String,
        sender: SenderKind = SenderKind.BUSINESS_HEADER,
    ) = findMovement(MessageText.of(body), sender)

    private fun moves(
        direction: MoneyDirection,
        vararg bodies: String,
    ) = bodies.forEachIndexed { case, body -> assertEquals(direction, find(body)?.direction, "case $case") }

    private fun still(
        vararg bodies: String,
        sender: SenderKind = SenderKind.BUSINESS_HEADER,
    ) = bodies.forEachIndexed { case, body -> assertNull(find(body, sender), "case $case") }

    private fun amountOf(body: String): Long? {
        val text = MessageText.of(body)
        val movement = findMovement(text, SenderKind.BUSINESS_HEADER) ?: return null
        return text.words[movement.amount].amount?.paise
    }

    @Test
    fun `each English debit word moves money out`() {
        val words = "debited spent withdrawn deducted paid transferred swiped charged".split(" ")
        moves(DEBIT, *words.map { "Rs 500 $it from a/c XX4821" }.toTypedArray())
    }

    @Test
    fun `each English credit word moves money in`() {
        moves(CREDIT, *listOf("credited", "received", "deposited").map { "Rs 500 $it in a/c XX4821" }.toTypedArray())
    }

    @Test
    fun `Hindi debit words move money out`() {
        val words =
            listOf(
                "डेबिट",
                "debit हुआ",
                "कटा",
                "कटी",
                "कटे",
                "कट गए",
                "निकाला",
                "निकाली",
                "निकाले",
                "भेजा",
                "भेजी",
                "भेजे",
                "भुगतान किया",
                "भुगतान हुआ",
            )
        moves(DEBIT, *words.map { "खाते से ₹500 $it" }.toTypedArray())
    }

    @Test
    fun `Hinglish debit words move money out`() {
        val words =
            listOf(
                "debit hua",
                "debit ho gaya",
                "kata",
                "kati",
                "kate hain",
                "kat gaye",
                "nikala",
                "nikale",
                "nikaale",
                "bheja",
                "bheje",
            )
        moves(DEBIT, *words.map { "khaate se Rs 500 $it" }.toTypedArray())
    }

    @Test
    fun `Hindi and Hinglish credit words move money in`() {
        val words =
            listOf(
                "क्रेडिट",
                "credit हुआ",
                "credit ho gaya",
                "जमा",
                "jama",
                "प्राप्त",
                "मिला",
                "मिली",
                "मिले",
                "mila",
                "mili",
                "mile hain",
            )
        moves(CREDIT, *words.map { "खाते में ₹500 $it" }.toTypedArray())
    }

    @Test
    fun `sent counts only with the amount within two words`() {
        moves(DEBIT, "Rs 500 sent from a/c XX4821", "Sent total of Rs 500 from a/c XX4821")
        still("Rs 500 was the sum that we then sent from a/c XX4821", "Sent from our own head office Rs 500 a/c XX4821")
    }

    @Test
    fun `dr and cr directly after an amount give the direction`() {
        moves(DEBIT, "A/c XX4821 Rs 500 Dr", "A/c XX4821 INR 500Dr")
        moves(CREDIT, "A/c XX4821 Rs 500 Cr", "A/c XX4821 INR 500.00Cr")
        still("Dr Sharma: fee Rs 500, bring your health card", "A/c XX4821 Rs 500. Dr Rao will call")
    }

    @Test
    fun `an amount and an account word are needed`() {
        still("Money debited from a/c XX4821", "Rs 500 debited", "Rs 500 debited from your savings")
        val far = "debited one two three four five six seven eight nine Rs 500 a/c"
        still(far)
        moves(DEBIT, "debited one two three four five six seven eight Rs 500 a/c")
    }

    @Test
    fun `each account word or masked number will do`() {
        val words =
            listOf(
                "a/c",
                "acct",
                "account",
                "card",
                "bank",
                "ATM",
                "UPI",
                "wallet",
                "खाता",
                "खाते",
                "कार्ड",
                "वॉलेट",
                "khata",
                "khate",
                "XX4821",
                "XX-4821",
                "**4821",
                "ending 4821",
            )
        moves(DEBIT, *words.map { "Rs 500 debited via $it" }.toTypedArray())
    }

    @Test
    fun `a balance or a limit is not the amount that moved`() {
        val cases =
            listOf(
                "Bal Rs 900, debited Rs 500 from a/c",
                "a/c debited. Balance Rs 900. Amount Rs 500",
                "Avl limit INR 900 spent INR 500 on card",
                "Avl lmt INR 900 spent INR 500 on card",
                "available limit is Rs 900, spent Rs 500 on card",
                "Avl bal: Rs 900 debited Rs 500 a/c",
                "खाते में शेष ₹900, ₹500 कटे",
                "बैलेंस ₹900 है, खाते से ₹500 कटे",
                "कार्ड उपलब्ध सीमा ₹900, ₹500 कटे",
            )
        cases.forEachIndexed { case, body -> assertEquals(50_000L, amountOf(body), "case $case") }
        still("Debited from a/c. Balance Rs 900")
    }

    @Test
    fun `words of hope or condition before the movement word stop it`() {
        val before = listOf("will be", "to be", "would be", "get", "up to", "upto", "win", "earn", "if")
        still(*before.map { "a/c: Rs 500 $it credited" }.toTypedArray())
        still("If your a/c is not debited Rs 500")
        moves(DEBIT, "Rs 500 debited from a/c XX4821. If not you, call us", "If late. Rs 500 debited from a/c")
        moves(DEBIT, "if one two three four five Rs 500 debited from a/c")
    }

    @Test
    fun `a future or a request after the movement word stops it`() {
        still(
            "खाते से ₹500 डेबिट होगा",
            "खाते से ₹500 डेबिट हो जाएगा",
            "खाते में ₹500 जमा करें",
            "खाते में ₹500 जमा कर दीजिए",
            "khaate me Rs 500 jama kar karein",
            "khaate me Rs 500 jama kijiye",
            "khaate me Rs 500 jama hoga",
            "खाते में ₹500 भेजे जाएंगे",
        )
    }

    @Test
    fun `a failed or requested payment moved nothing`() {
        still(
            "Payment failed: Rs 500 debited from a/c",
            "Rs 500 paid by card was declined",
            "Rs 500 transferred from a/c requested",
            "खाते से ₹500 कटे नहीं, भुगतान विफल",
            "khaate se Rs 500 kate hain par payment fail ho gaya",
        )
        moves(
            DEBIT,
            "Rs 1,000 debited from a/c as requested",
            "Rs 500 debited from a/c, if failed it is returned",
            "Rs 500 debited from a/c. Failed? Call us",
        )
    }

    @Test
    fun `a person talking is not an account movement`() {
        val talk =
            listOf(
                "I paid Rs 500 from my account",
                "I've sent Rs 500 by UPI",
                "I have transferred Rs 500 to your bank",
                "We paid Rs 500 by card",
                "hum ne bank se Rs 500 nikale",
                "हम ने बैंक से ₹500 निकाले",
                "maine account me Rs 500 bheje",
                "मैंने खाते में ₹500 भेजे",
                "Sent Rs 500 by UPI",
            )
        still(*talk.toTypedArray(), sender = SenderKind.PHONE_NUMBER)
        moves(DEBIT, "We have debited Rs 500 from a/c XX4821", "Sent Rs 500 by UPI")
        assertEquals(DEBIT, find("Dear customer, we paid Rs 5 by card", SenderKind.PHONE_NUMBER)?.direction)
        assertEquals(DEBIT, find("प्रिय ग्राहक, we paid Rs 5 by card", SenderKind.PHONE_NUMBER)?.direction)
        assertEquals(DEBIT, find("We have debited Rs 500 from a/c", SenderKind.PHONE_NUMBER)?.direction)
        assertEquals(DEBIT, find("Rs 500 paid by card. I will call", SenderKind.PHONE_NUMBER)?.direction)
    }

    @Test
    fun `an unsaved person asking about money is no movement`() {
        still("Rs 500 bheja, mila kya?", "maine Rs 500 bhej diye", sender = SenderKind.PHONE_NUMBER)
    }

    @Test
    fun `received followed by your request is not money`() {
        val things = listOf("request", "application", "order", "complaint", "query", "documents")
        still(*things.map { "Bank: we received your $it for Rs 500" }.toTypedArray())
    }

    @Test
    fun `money that someone else says they sent is not a debit`() {
        still("aapke khaate me Rs 500 aa gaye, Imran ne bheje", "खाते में ₹500, आशा ने भेजे")
        moves(DEBIT, "khaate se Rs 500 aap ne bheje")
    }

    @Test
    fun `a credit card or debit card is not a movement word`() {
        moves(DEBIT, "आपके क्रेडिट कार्ड से ₹500 कटे", "डेबिट कार्ड से ₹500 निकाले")
        still("क्रेडिट कार्ड ₹500", "डेबिट कार्ड ₹500")
    }

    @Test
    fun `the first movement word that counts sets the direction`() {
        moves(DEBIT, "Rs 500 debited from a/c XX4821 and credited to Asha")
        moves(CREDIT, "a/c credited Rs 500, debited from Asha")
        moves(CREDIT, "If debited wrongly call. Rs 500 credited to a/c")
    }

    @Test
    fun `the RULE-25 examples`() {
        moves(DEBIT, "Rs 1,240.00 debited from a/c ending 4821 at Green Leaf Cafe on 27-Dec.")
        moves(CREDIT, "आपके खाते 4821 में ₹52,000 जमा हुए।")
        still("Suvidha Power bill Rs 2,180 ka due hai, last date 2 Jan.")
    }

    @Test
    fun `the money rows of RULE-34`() {
        moves(CREDIT, "Refund of Rs 899 for order 7690 credited to your a/c.")
        still(
            "Your parcel is out for delivery. Pay Rs 499 cash on delivery.",
            "Out for delivery today. Amount to pay: Rs 250.",
            "Recharge with Rs 299 and get 2 GB free!",
            "Your plan expires on 1 Jan. Recharge with Rs 299 to stay active.",
            "Nila Bank: pre-approved loan of Rs 5,00,000 for you. Apply now.",
            "Pay now and get 10% off your next order.",
            "Your Suvidha Power bill of Rs 2,180 is due 2 Jan. Pay online, get 1% cashback.",
            "Get Rs 100 cashback credited to your wallet on your next order.",
            "Your EMI of Rs 5,000 will be debited on 5 Jan.",
        )
        moves(
            DEBIT,
            "INR 1,200.00 spent at Big Sale Mart on XX4821.",
            "Rs 850 debited from XX1234 towards Deal Bazaar",
            "Rs 500.00 debited from a/c XX4821. If not you, call +91 55500 00001.",
            "A/C XX1234 debited by 500.0 on 28-Dec",
            "Rs 500 withdrawn at ATM from XX1234",
            "Rs 1,000 debited from a/c as requested",
        )
        still("Dr Sharma: consultation fee Rs 500. Bring your health card.", sender = SenderKind.PHONE_NUMBER)
    }

    @Test
    fun `movement wording is asked for without counting it`() {
        assertTrue(hasMovementWording(MessageText.of("Get Rs 100 cashback credited on your next order")))
        assertTrue(hasMovementWording(MessageText.of("Rs 500 will be debited")))
        assertTrue(!hasMovementWording(MessageText.of("Rs 500 off on every order")))
        assertTrue(!hasMovementWording(MessageText.of("Money debited")))
        assertTrue(!hasMovementWording(MessageText.of("क्रेडिट कार्ड पर ₹500 की छूट")))
    }

    @Test
    fun `a very long message finishes in time`() {
        val bodies = listOf("Rs 1 debited ".repeat(2_000), "if failed ".repeat(2_000), "1".repeat(100_000))
        val started = System.nanoTime()
        bodies.forEach { find(it, SenderKind.PHONE_NUMBER) }
        assertTrue(System.nanoTime() - started < 2_000_000_000L)
    }
}
