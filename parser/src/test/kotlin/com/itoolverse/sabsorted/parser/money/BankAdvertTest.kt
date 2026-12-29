// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection.CREDIT
import com.itoolverse.sabsorted.parser.MoneyDirection.DEBIT
import com.itoolverse.sabsorted.parser.SenderKind
import org.junit.jupiter.api.Test

class BankAdvertTest {
    @Test
    fun `a wider word in a sentence that sells something moves nothing`() {
        still(
            "Make a purchase of Rs 500 with your card and get a gift",
            "Make a purchase of Rs 500 with your card",
            "Purchase of Rs 999 or more with your card wins a gift",
            "Shop using your card for Rs 2000 and save Rs 200",
            "Using your card for Rs 2000 or more? Enjoy lounge access",
            "Kharcha kam karein, card se Rs 100 bachayein",
            "कार्ड से ₹100 का खर्च करके ₹10 बचाएं",
        )
        val talk =
            listOf("off", "10%", "get", "offer", "cashback", "win", "wins", "gift", "save", "enjoy", "or more")
        val wordings =
            listOf(
                "Purchase of Rs 500 on card",
                "Txn of Rs 500 on card",
                "Transaction of Rs 500 on card",
                "card se Rs 500 ka kharcha",
            )
        still(*wordings.flatMap { wording -> talk.map { "$wording $it" } }.toTypedArray())
        still("Using your card for Rs 500 gets you 10% more")
    }

    @Test
    fun `the card wordings are stopped by a selling word but not by a percentage alone`() {
        val talk = listOf("off", "get", "offer", "cashback", "win", "wins", "gift", "save", "enjoy", "or more")
        val wordings = listOf("Using your card for Rs 500", "card use hua Rs 500")
        still(*wordings.flatMap { wording -> talk.map { "$wording $it" } }.toTypedArray())
        moves(DEBIT, *wordings.map { "$it incl 2% surcharge" }.toTypedArray())
    }

    @Test
    fun `an alert that names the card is no advert`() {
        moves(
            DEBIT,
            "Purchase of Rs 500 on card XX4821 at The Gift Studio",
            "Txn of Rs 500 on card XX4821 at Save More Mart",
            "Purchase of Rs 500 on card XX4821 incl 2% surcharge",
            "Transaction of Rs 500 on a/c 0032 at Gift Hub",
            "Transaction of Rs 500 on a/c no. 0032 at Gift Hub",
            "Purchase of Rs 500 on card ending 4821 at Gift Hub",
            "card XX4821 se Rs 500 ka kharcha, Save More Mart",
        )
    }

    @Test
    fun `a charge for something that failed did move`() {
        moves(
            DEBIT,
            "Rs 590 charged to a/c XX4821 for unsuccessful auto-debit",
            "Rs 590 debited from a/c XX4821 towards charges, mandate not processed",
            "Rs 590 debited from a/c XX4821 as penalty, payment failed",
            "Rs 590 debited from a/c XX4821 as fee, mandate declined",
            "खाते से ₹590 कटे, शुल्क, भुगतान विफल",
        )
        still(
            "Your transaction of Rs 500 on card XX4821 was unsuccessful",
            "Rs 500 debit from a/c XX4821 failed, no charges apply",
            "Rs 500 debited from a/c XX4821 failed, no charges apply",
            "Rs 500 charged on card XX4821 failed",
        )
    }

    @Test
    fun `an advert in the next sentence leaves the alert a movement`() {
        moves(
            DEBIT,
            "Purchase of Rs 900 on card XX4821. Get 5% cashback next time",
            "Txn of Rs 900 on card XX4821. Win a gift",
            "card se Rs 900 ka kharcha hua. Offer dekhein",
        )
    }

    @Test
    fun `a withdrawal that was only asked for moved nothing`() {
        still("Your withdrawal request of Rs 500 from a/c XX4821", "WDL request Rs 500 a/c XX4821")
    }

    @Test
    fun `an unsuccessful payment moved nothing`() {
        val words =
            listOf(
                "was unsuccessful",
                "was not successful",
                "could not be processed",
                "was not processed",
                "असफल",
                "विफल",
                "fail hua",
                "fail हुआ",
                "फेल",
            )
        still(*words.map { "Your transaction of Rs 500 on card XX4821 $it" }.toTypedArray())
    }

    @Test
    fun `a purchase or withdrawal from a phone number is not counted`() {
        still(
            "Purchase of Rs 500 on card XX4821",
            "ATM withdrawal of Rs 500 a/c XX4821",
            "ATM WDL Rs 500 a/c XX4821",
            sender = SenderKind.PHONE_NUMBER,
        )
    }

    @Test
    fun `money taken from the reader's account by someone else is a debit`() {
        moves(
            DEBIT,
            "Imran ne aapke account se Rs 500 bheje",
            "Imran ne aapke bank account se Rs 500 bheje",
            "Imran ne aapke account XX4821 se Rs 500 bheje",
            "आशा ने आपके खाते से ₹500 भेजे",
            "Imran ne Rs 500 from your account bheje",
        )
        moves(CREDIT, "Imran ne aapke account me Ravi se le kar Rs 500 bheje")
    }

    @Test
    fun `for or towards lifts a failure only when the failure word stands directly after it`() {
        moves(
            DEBIT,
            "Rs 590 charged to a/c XX4821 for unsuccessful auto-debit",
            "Rs 590 debited from a/c XX4821 for failed mandate",
            "Rs 590 debited from a/c XX4821 towards bounced cheque",
            "Rs 590 debited from a/c XX4821, charges, mandate declined",
        )
        still(
            "Txn of Rs 500 on card XX4821 for Netflix failed",
            "Rs 500 debit from a/c XX4821 for SIP was unsuccessful",
            "Rs 500 debited from a/c XX4821 for SIP was unsuccessful",
            "Rs 500 paid from a/c XX4821 for your order failed",
            "Rs 500 debited from a/c XX4821 towards SIP, not processed",
        )
    }

    @Test
    fun `using a numbered card is a movement unless a reward is offered`() {
        moves(
            DEBIT,
            "Using your card XX1010 for Rs 640 at Gift House",
            "Thank you for using card ending 1010 for Rs 640 at Save More Mart",
        )
        val talk = listOf("off", "get", "gets", "offer", "offers", "cashback")
        still(*talk.map { "Using your card XX4821 for Rs 2000 $it" }.toTypedArray())
        still("Get 5% off using your card XX4821 for Rs 2000")
    }

    @Test
    fun `discounts and spending floors sell something too`() {
        still(
            "Instant 10% discount using your card for Rs 5000 and above",
            "Flat 10% back using your card for Rs 2000",
        )
        val talk = listOf("discount", "discounts", "5% back", "and above", "or above")
        val wordings =
            listOf("Purchase of Rs 500 on card", "Using your card for Rs 500", "card use hua Rs 500")
        still(*wordings.flatMap { wording -> talk.map { "$wording $it" } }.toTypedArray())
    }

    @Test
    fun `an offer that names the card still sells something`() {
        still(
            "Offer on card XX4821: purchase of Rs 3000 and get Rs 300 back",
            "Do a txn of Rs 500 on card XX4821 to win a gift",
        )
        val talk = listOf("off", "get", "gets", "offer", "cashback", "discount", "to win")
        val wordings =
            listOf(
                "Purchase of Rs 500 on card XX4821",
                "Txn of Rs 500 on card XX4821",
                "Transaction of Rs 500 on card XX4821",
                "card XX4821 se Rs 500 ka kharcha",
                "Using your card XX4821 for Rs 500",
            )
        still(*wordings.flatMap { wording -> talk.map { "$wording $it" } }.toTypedArray())
    }

    @Test
    fun `a charge lifts a failure only when the failure is set apart from it`() {
        moves(
            DEBIT,
            "Rs 590 debited from a/c XX4821 towards charges, mandate not processed",
            "ECS return charges Rs 590 debited from a/c XX4821 as mandate failed",
            "Penalty of Rs 590 debited from a/c XX4821, ECS mandate declined",
            "Rs 590 debited from a/c XX4821 as charges since mandate failed",
            "Rs 590 debited from a/c XX4821 as charges because mandate failed",
            "Rs 590 debited from a/c XX4821 as charges due to mandate failed",
        )
        still(
            "Txn of Rs 500 on card XX4821 for exam fee failed",
            "Rs 500 debit from a/c XX4821 towards school fee declined",
            "Rs 500 debited from a/c XX4821 towards school fee declined",
            "Rs 500 debit from a/c XX4821 failed, no charges apply",
            "Rs 500 debited from a/c XX4821 failed, no charges apply",
            "Payment failed, no charges debited from a/c XX4821 Rs 500",
        )
    }

    @Test
    fun `a request that was only taken down is no credit`() {
        val words = listOf("received", "is received", "pending", "registered")
        still(*words.map { "Your withdrawal request of Rs 500 from your wallet is $it" }.toTypedArray())
        still(*words.map { "Your request of Rs 500 to your a/c is $it" }.toTypedArray())
        still("Your withdrawal request of Rs 500 from your wallet is received")
        moves(CREDIT, "Rs 500 received in a/c XX4821 on your request")
    }

    @Test
    fun `a request named beside money that came does not stop it`() {
        moves(
            CREDIT,
            "Rs 500 credited to a/c XX4821 against your request registered on 1 Dec",
            "As per your request, Rs 500 received in a/c XX4821",
            "Rs 500 deposited in a/c XX4821, request registered",
            "request registered: a/c XX4821 में ₹500 जमा",
            "request registered: a/c XX4821 में ₹500 क्रेडिट",
        )
        still("Your withdrawal request of Rs 500 from your wallet is received")
    }
}
