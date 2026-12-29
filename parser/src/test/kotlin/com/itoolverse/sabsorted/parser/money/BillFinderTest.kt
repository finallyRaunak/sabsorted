// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.BillKind
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.datesIn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class BillFinderTest {
    private val arrival = LocalDate.of(2026, 12, 20)

    private fun find(
        body: String,
        sender: SenderKind = SenderKind.BUSINESS_HEADER,
    ): Bill? {
        val text = MessageText.of(body)
        return findBill(text, sender, datesIn(text, arrival))
    }

    private fun bills(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertNotNull(find(body), "case $case") }

    private fun none(
        vararg bodies: String,
        sender: SenderKind = SenderKind.BUSINESS_HEADER,
    ) = bodies.forEachIndexed { case, body -> assertNull(find(body, sender), "case $case") }

    private fun paise(body: String): Long? {
        val text = MessageText.of(body)
        val bill = findBill(text, SenderKind.BUSINESS_HEADER, datesIn(text, arrival))
        return bill?.amount?.let { text.words[it].amount?.paise }
    }

    @Test
    fun `each bill word with a due word and an amount is a bill`() {
        val words =
            listOf(
                "bill",
                "EMI",
                "instalment",
                "installment",
                "premium",
                "loan",
                "card",
                "recharge",
                "plan",
                "subscription",
                "mandate",
                "fee",
                "fees",
                "rent",
                "tax",
                "बिल",
                "किस्त",
                "प्रीमियम",
                "रिचार्ज",
                "फ़ीस",
                "kist",
            )
        bills(*words.map { "Your $it of Rs 500 is due" }.toTypedArray())
        bills("कार्ड XX8876 का बकाया ₹4,208", "आपके कार्ड पर ₹4,208 देय")
        none("कार्ड ₹500 की अंतिम तारीख", "बकाया एक दो तीन चार पाँच कार्ड ₹500")
    }

    @Test
    fun `each due word makes a bill`() {
        val words =
            listOf(
                "due",
                "overdue",
                "outstanding",
                "last date",
                "pay by",
                "bill generated",
                "bill is ready",
                "bill ban gaya",
                "बिल बन गया",
                "expires",
                "expiring",
                "ends soon",
                "recharge before",
                "will be debited",
                "auto-debit",
                "autopay",
                "डेबिट होगा",
                "debit hoga",
                "debit ho jayega",
                "कटेगा",
                "कटेगी",
                "कटेंगे",
                "katega",
                "katenge",
                "कट जाएगा",
                "kat jayega",
                "देय",
                "बकाया",
                "अंतिम तारीख",
                "आखिरी तारीख",
                "aakhri tareekh",
                "aakhri tarikh",
                "akhri tarikh",
                "समाप्त होने",
                "समाप्त होगा",
                "समाप्त हो जाएगा",
                "खत्म होगा",
                "खत्म हो",
                "खत्म होने",
                "khatam hoga",
                "khatam ho",
                "khatam hone",
                "due hai",
                "bhar dein",
                "भर दें",
            )
        bills(*words.map { "Plan Rs 500 $it" }.toTypedArray())
    }

    @Test
    fun `due to, and words near an offer, are not due words`() {
        none("Plan Rs 500 closed due to rain")
        none(
            "Recharge offer expires today Rs 500",
            "Recharge sale ends soon Rs 500",
            "Plan discount expiring Rs 500",
            "रिचार्ज ऑफ़र ₹500 expires",
        )
        bills("Offer one two three four five your plan of Rs 500 expires")
    }

    @Test
    fun `a finished plan from a person is not a due word`() {
        val body = "Mera plan khatam ho gaya, Rs 200 bhejo"
        val hindi = "मेरा रिचार्ज खत्म हो गया, ₹200 भेजो"
        none(body, hindi, sender = SenderKind.PHONE_NUMBER)
        bills(body, hindi)
    }

    @Test
    fun `payment on delivery is not a bill`() {
        none(
            "Bill Rs 500 due, cash on delivery",
            "Bill Rs 500 due. COD",
            "Bill Rs 500 due, pay on delivery",
        )
    }

    @Test
    fun `a bill word, a due word and an amount or a date are all needed`() {
        none("Your bill is ready", "Rs 500 is due", "Your bill of Rs 500")
        bills("Your bill is due 2 Jan", "Your bill of Rs 500 is due")
    }

    @Test
    fun `the amount and the due date are read next to the due word`() {
        val body = "Rs 100 spent on 16-12-26. Bill of Rs 900 is due on 05-01-27."
        assertEquals(90_000L, paise(body))
        assertEquals(LocalDate.of(2027, 1, 5), find(body)?.dueDate)
        assertEquals(1_284_000L, paise("Card: total due Rs 12,840, minimum due Rs 642, pay by 22-12-26"))
        assertEquals(1_284_000L, paise("Card: minimum due Rs 642, total due Rs 12,840"))
        assertEquals(50_000L, paise("Bill due: Rs 500. Avl limit Rs 900"))
        assertEquals(50_000L, paise("Card outstanding balance Rs 500"))
        assertNull(find("Your bill is due soon. Balance Rs 900")?.amount)
        assertEquals(arrival.plusDays(1), find("आपका प्लान कल समाप्त होगा। ₹239 से रिचार्ज करें।")?.dueDate)
        assertNull(find("Bill Rs 500 is due. one two three four five six seven eight nine 2 Jan")?.dueDate)
    }

    @Test
    fun `the kind of bill comes from the bill word`() {
        val cases =
            mapOf(
                "Your electricity bill of Rs 5 is due" to BillKind.BILL,
                "Loan a/c: EMI of Rs 5 is due" to BillKind.INSTALMENT,
                "Rs 5 is due on credit card 0917" to BillKind.CARD,
                "Your card bill of Rs 5 is due" to BillKind.CARD,
                "Recharge of Rs 5, plan expires" to BillKind.RECHARGE,
                "School fees Rs 5 due" to BillKind.FEE,
                "Premium of Rs 5 due" to BillKind.OTHER,
            )
        cases.entries.forEachIndexed { case, (body, kind) -> assertEquals(kind, find(body)?.kind, "case $case") }
    }

    @Test
    fun `the RULE-25 and RULE-34 examples`() {
        bills(
            "Suvidha Power bill Rs 2,180 ka due hai, last date 2 Jan.",
            "Your plan expires on 1 Jan. Recharge with Rs 299 to stay active.",
            "Your Suvidha Power bill of Rs 2,180 is due 2 Jan. Pay online, get 1% cashback.",
            "Your EMI of Rs 5,000 will be debited on 5 Jan.",
        )
        none(
            "Your parcel is out for delivery. Pay Rs 499 cash on delivery.",
            "Out for delivery today. Amount to pay: Rs 250.",
            "Recharge with Rs 299 and get 2 GB free!",
            "Nila Bank: pre-approved loan of Rs 5,00,000 for you. Apply now.",
            "Pay now and get 10% off your next order.",
            "Rs 1,000 debited from a/c as requested",
        )
        none("Dr Sharma: consultation fee Rs 500. Bring your health card.", sender = SenderKind.PHONE_NUMBER)
    }

    @Test
    fun `a very long message finishes in time`() {
        val bodies = listOf("bill due Rs 1 ".repeat(2_000), "due 2 Jan ".repeat(2_000), "1".repeat(100_000))
        val started = System.nanoTime()
        bodies.forEach { find(it) }
        assertTrue(System.nanoTime() - started < 2_000_000_000L)
    }

    @Test
    fun `the day a bill was made is not its due date`() {
        val due = LocalDate.of(2026, 12, 15)
        assertEquals(due, find("Bill generated on 01-12-26 for Rs 500, due date 15-12-26")?.dueDate)
        assertEquals(due, find("Your bill generated on 1 Dec. Due date 15 Dec")?.dueDate)
        assertEquals(due, find("Bill of Rs 500 dated 01-12-26 is ready, due 15-12-26")?.dueDate)
        assertEquals(due, find("Your bill is ready. Rs 500 by 15 Dec")?.dueDate)
        assertEquals(due, find("Bill generated 2 Dec, Rs 500, pay by 15 Dec")?.dueDate)
        assertEquals(due, find("आपका बिल बन गया है 2 दिसंबर, अंतिम तारीख 15 दिसंबर")?.dueDate)
        assertNull(find("Your bill generated on 1 Dec for Rs 500")?.dueDate)
    }

    @Test
    fun `a debit that will be made is a due word`() {
        bills("आपके खाते से EMI ₹500 डेबिट किया जाएगा", "Mandate: Rs 500 debit kiya jayega", "EMI Rs 500 kategi")
        none("आपके खाते से ₹500 डेबिट किया जाएगा")
    }

    @Test
    fun `wider due words make a bill`() {
        val words = listOf("dues", "payable by", "payable on", "minimum due", "total due", "min due")
        bills(*words.map { "Card $it Rs 500" }.toTypedArray())
        assertEquals(2_311_000L, paise("CARD 7781 DUES 23,110.00 PAYABLE BY 2026-12-08"))
    }

    @Test
    fun `an advert to borrow or buy is not a bill`() {
        none(
            "Loan EMI due, apply now Rs 500",
            "Loan EMI Rs 500 due, apply karein",
            "लोन की किस्त ₹500 देय, अभी अप्लाई करें",
            "Pre-approved loan, EMI Rs 500 due later",
            "A loan of Rs 5,00,000 is waiting for you, pay by 5 Jan",
            "Recharge offers expires today Rs 500",
            "Recharge sales ends soon Rs 500",
            "Plan discounts expiring Rs 500",
            "Bill Rs 500 payable on delivery",
        )
        bills("Loan of Rs 500: EMI due. Thank you. More for you soon")
    }

    @Test
    fun `an offer of credit beside a dated bill does not hide it`() {
        bills(
            "Your card bill of Rs 12,840 is due on 5 Jan. Convert to EMI, apply now",
            "EMI of Rs 2,000 due 5 Jan. Pre-approved top-up available",
            "Your card bill of Rs 500 is due. Apply now",
        )
        none(
            "Loan of Rs 5,00,000 for you, last date 31 Dec. Apply now",
            "Card bill due? Apply now",
        )
    }

    @Test
    fun `having no dues is not having a due`() {
        none(
            "Your card has no dues. Rs 500",
            "Card: nil dues, Rs 500",
            "Loan account: zero dues as on 5 Jan",
            "No due on your card, Rs 500",
        )
    }

    @Test
    fun `an advert after the due word and its date leaves the bill`() {
        bills(
            "Your card bill of Rs 500 is due on 5 Jan. Set up autopay, apply now",
            "Card bill Rs 12,840 due on 5 Jan, convert to EMI, apply now",
            "EMI of Rs 500 due 5 Jan, apply now",
        )
        none(
            "Apply now for a loan, first EMI due on 5 Jan",
            "Loan of Rs 5,00,000 for you, EMI due on 5 Jan",
        )
    }

    @Test
    fun `no before a point or a number means number`() {
        bills("Bill no. 4821 due on 5 Jan Rs 500", "Card no. due on 5 Jan Rs 500")
    }

    @Test
    fun `a loan on offer is not a bill`() {
        none(
            "Personal loan up to Rs 5,00,000, last date 31 Dec, apply now",
            "Personal loan upto Rs 5,00,000, last date 31 Dec",
            "A loan of up to Rs 5,00,000, last date 31 Dec",
        )
    }

    @Test
    fun `alerts that carry a minimum keep their amount`() {
        assertEquals(2_311_000L, paise("CARD XX4821 TOTAL DUES 23,110.00 MIN DUE 1,155.00 PAYABLE BY 08-12-26"))
    }

    @Test
    fun `a loan offered after a dated bill does not hide it`() {
        bills(
            "Your EMI of Rs 2,000 is due on 5 Jan. Get a top-up loan up to Rs 5,00,000",
            "Card bill of Rs 12,840 due 5 Jan. Avail loan up to Rs 5 lakh on your card",
        )
        none("Personal loan up to Rs 5,00,000, last date 31 Dec, apply now")
    }
}
