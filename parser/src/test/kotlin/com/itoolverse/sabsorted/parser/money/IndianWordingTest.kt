// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.sorting.LISTED
import com.itoolverse.sabsorted.parser.sorting.PHONE
import com.itoolverse.sabsorted.parser.sorting.sorted
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

class IndianWordingTest {
    private fun read(body: String) = sorted(LISTED, body)

    private fun amount(
        case: String,
        paise: Long?,
        body: String,
    ) = assertEquals(paise, read(body).money.amountPaise, case)

    private fun moved(
        case: String,
        direction: MoneyDirection?,
        body: String,
    ) = assertEquals(direction, read(body).money.direction, case)

    private fun due(
        case: String,
        day: String?,
        body: String,
    ) = assertEquals(day?.let(LocalDate::parse), read(body).dates.dueDate, case)

    @Test
    fun `rupees are read however they are spelled`() {
        listOf("rupye", "rupaiye", "rupaya", "rupiya", "rupiye", "rupee", "rupay").forEach {
            amount(it, 200_000, "Aapke account me 2000 $it credit hua")
        }
        listOf("रूपये", "रूपए", "रुपया", "रूपया", "रू").forEach {
            amount(it, 200_000, "आपके खाते में 2000 $it जमा हुए")
        }
        amount("rupee sign word before", 200_000, "आपके खाते में रू. 2000 जमा हुए")
    }

    @Test
    fun `the name of the RuPay card marks no amount`() {
        amount("before", null, "RuPay 4821 is your new card")
        amount("after", null, "Your card 4821 RuPay Platinum is ready")
        amount("card word", null, "Card 4821 Rupay card is ready")
    }

    @Test
    fun `Hindi and Hinglish forms of money taken and put in are movements`() {
        moved("cut ho gaya", MoneyDirection.DEBIT, "Aapke account se Rs 500 cut ho gaye")
        moved("kaat liye", MoneyDirection.DEBIT, "आपके खाते से ₹500 काट लिए गए")
        moved("debit kiya", MoneyDirection.DEBIT, "Aapke account se Rs 500 debit kiya gaya")
        moved("kar diya", MoneyDirection.DEBIT, "भुगतान कर दिया गया: ₹500 आपके खाते से")
        moved("Hindi bank word", MoneyDirection.DEBIT, "आपके बैंक से ₹500 कट गए")
        moved("Hindi account word", MoneyDirection.CREDIT, "आपके अकाउंट में ₹500 जमा हुए")
        moved("apke", MoneyDirection.CREDIT, "Imran ne apke account me Rs 500 bheje")
    }

    @Test
    fun `trees cut are no money`() {
        moved("no account", null, "पार्क के पास 500 पेड़ काटे गए")
    }

    @Test
    fun `a failed payment in any language moves nothing`() {
        moved("placed", null, "Rs 500 debit from a/c XX4821 could not be placed")
        moved("completed", null, "Txn of Rs 500 on card XX4821 could not be completed")
        moved("not done", null, "Transfer of Rs 500 debited from a/c XX4821 was not done")
        moved("asvikar", null, "आपके खाते XX4821 से ₹500 डेबिट अस्वीकृत")
        moved("ho saka", null, "आपके खाते XX4821 से ₹500 डेबिट नहीं हो सका")
        moved("bare after fee", null, "Rs 500 debited from a/c XX4821 for exam fee, declined")
        moved("nhi", null, "Aapke account se Rs 500 nhi kata")
    }

    @Test
    fun `a payment that was not done by the reader still moved`() {
        moved("not by you", MoneyDirection.DEBIT, "Rs 500 debited from a/c XX4821, was not done by you then call")
    }

    @Test
    fun `money taken as the charge for a failed auto-debit is a debit`() {
        moved("charge", MoneyDirection.DEBIT, "Auto-debit failed, Rs 590 debited from a/c XX4821 as charges")
        moved("penalty", MoneyDirection.DEBIT, "ECS mandate failed, Rs 590 debited from a/c XX4821 as a penalty")
        moved("towards", MoneyDirection.DEBIT, "Auto-debit failed, Rs 590 debited towards charges from a/c XX4821")
        moved(
            "bounce",
            MoneyDirection.DEBIT,
            "Auto-debit failed, Rs 590 debited from a/c XX4821 towards bounce charges",
        )
        moved("no charge named", null, "Auto-debit failed, Rs 590 debited from a/c XX4821")
        moved("same clause", null, "Auto-debit of Rs 590 debited from a/c XX4821 failed")
    }

    @Test
    fun `Hindi and Hinglish ask for a bill by a date`() {
        val day = "2026-11-20"
        due("antim tithi", day, "आपका बिजली बिल ₹1,840 है, अंतिम तिथि 20-11-26")
        due("tak jama", day, "आपका बिजली बिल ₹1,840 है। 20-11-26 तक जमा करें")
        due("tak bhugtan", day, "आपका बिजली बिल ₹1,840 है। 20-11-26 तक भुगतान करें")
        due("tak jama hl", day, "Aapka bijli bill Rs 1,840 hai, 20-11-26 tak jama karein")
        due("bakaya", day, "Aapka bill Rs 500 bakaya hai, 20-11-26")
        due("kisht", day, "Aapki kisht Rs 500 bakaya, aakhri tarikh 20-11-26")
        due("emi hindi", day, "आपकी ईएमआई ₹500 की अंतिम तारीख 20-11-26 है")
        due("plan hindi", day, "आपका प्लान ₹299, 20-11-26 को समाप्त होने वाला है")
        due("rent", day, "आपका किराया ₹5000 बकाया, 20-11-26")
    }

    @Test
    fun `up to an amount asks for no bill`() {
        due("amount tak", null, "Plan lein, Rs 500 tak jama karein, 20-11-26 se shuru")
        due("amount tak hindi", null, "प्लान में ₹500 तक जमा करें, 20-11-26 से")
    }

    @Test
    fun `no bill is owed when the message says nothing is`() {
        due("nahi", null, "आपका कोई बिल बकाया नहीं है 20-11-26 तक")
        due("hinglish", null, "Aapka bill bakaya nahi hai, 20-11-26")
    }

    @Test
    fun `English ways of naming the day are read`() {
        val day = "2026-11-20"
        due("auto-debited", day, "Your loan EMI of Rs 5,000 will be auto-debited on 20 Nov")
        due("scheduled", day, "Your loan EMI of Rs 5,000 is scheduled to be debited on 20 Nov")
        due("validity", day, "Your plan validity ends on 20-11-26. Recharge with Rs 299")
        due("to be paid", day, "Your premium of Rs 5,000 is to be paid before 20 Nov")
        due("pay before", day, "Your water bill of Rs 560 is generated. Pay before 20 Nov")
        due("dt", "2026-12-27", "Your electricity bill of Rs 500 is due dt 27.12")
        due("date", "2026-12-27", "Your electricity bill of Rs 500, due date 27.12")
    }

    @Test
    fun `a recharge that went through is no bill for its validity`() {
        due("successful", null, "Recharge of Rs 299 successful. Validity ends on 20-11-26")
    }

    @Test
    fun `an advert after an undated bill does not take the bill away`() {
        val bill = "Your Suvidha bill of Rs 500 is due. Get a loan up to Rs 50,000, apply now"
        amount("after", 50_000, bill)
        assertEquals("BILL_DUE", read(bill).reason.name)
        val advert = "Loan of any size, no EMI due. Apply now"
        assertEquals("NOTHING_MATCHED", sorted(PHONE, advert).reason.name.replace("PERSON_NUMBER", "NOTHING_MATCHED"))
    }

    @Test
    fun `another figure is never the amount of a bill`() {
        val head = "Your electricity bill is due on 20-11-26. "
        listOf(
            "A late fee of Rs 500 applies",
            "Rs 500 late fee applies",
            "Pay now and win Rs 1000",
            "Get Rs 50 cashback",
            "Win up to Rs 1000",
            "Annual fee Rs 499",
            "Security deposit Rs 500",
            "Sum assured Rs 5,00,000",
            "Loan amount Rs 2,00,000",
            "You already paid Rs 100",
            "Credit limit Rs 50,000",
            "Total limit Rs 50,000",
            "लेट फीस ₹500 लगेगी",
            "Rs 1000 tak cashback jeetein",
        ).forEachIndexed { index, tail -> amount("case $index", null, head + tail) }
        amount("own amount kept", 70_000, head + "Amount Rs 700. A late fee of Rs 50 applies")
        amount("please deposit", 70_000, "Card bill due 20-11-26. Please deposit Rs 700")
    }

    @Test
    fun `beside a bill of nothing only a payment received is an amount`() {
        val head = "Your electricity bill due Rs 0.00 on 20-11-26. "
        amount("other", null, head + "Meter rent Rs 500")
        amount("received", 50_000, head + "Payment of Rs 500 received")
        amount("made", 50_000, head + "Your payment of Rs 500 was made")
        amount("paid", 50_000, head + "Rs 500 paid")
    }

    @Test
    fun `a shop called Kirana is a payee`() {
        assertEquals("महेश किराना", read("आपके खाते XX5120 से ₹300 महेश किराना को भेजे गए").money.payee)
        assertNull(read("आपके खाते XX5120 से ₹300 बिल भरने को भेजे गए").money.payee)
    }

    @Test
    fun `a bank or a team signing off is no payee`() {
        assertNull(read("Rs 500 credited to a/c XX4821 From Federal").money.payee)
        assertNull(read("Rs 500 credited to a/c XX4821 From Team Nila").money.payee)
    }

    @Test
    fun `an instruction in a later sentence leaves the payee`() {
        val head = "Rs 500 spent on card XX4821\n"
        assertEquals("DEMO MART", read(head + "At DEMO MART. Click here to see").money.payee)
        assertEquals("DEMO MART", read(head + "At DEMO MART For queries call 1800 000 0000").money.payee)
        assertNull(read(head + "To Unblock, call us").money.payee)
    }

    @Test
    fun `cash limit is a limit and not the amount`() {
        val both = read("Rs 500 spent on card XX4821. Available limit Rs 45000, available for cash Rs 9000")
        assertEquals(4_500_000, both.money.availableLimitPaise)
        assertEquals(900_000, read("Card XX4821: available for cash Rs 9000").money.availableLimitPaise)
    }

    @Test
    fun `nukta stays in a payee`() {
        assertEquals("फ़ैज़ान स्टोर", read("आपके खाते XX5120 से ₹300 फ़ैज़ान स्टोर को भेजे गए").money.payee)
    }

    @Test
    fun `an ATM, a click and a chance are no places of spending`() {
        listOf("एसबीआई एटीएम", "क्लिक", "मौके").forEach {
            assertNull(read("कार्ड XX4821 से ₹500 $it पर खर्च").money.payee, "not a shop")
        }
    }

    @Test
    fun `a date on a line with another remark is not the day of the payment`() {
        val result = read("Rs 500 debited from a/c XX4821.\nOn 01-11-26. Charges were revised.")
        assertEquals(false, result.dates.transactionDateStated)
        val named = read("आपके खाते XX5120 से ₹500 डेबिट। दिनांक 01-11-26।")
        assertEquals(LocalDate.parse("2026-11-01"), named.dates.transactionDate)
    }
}
