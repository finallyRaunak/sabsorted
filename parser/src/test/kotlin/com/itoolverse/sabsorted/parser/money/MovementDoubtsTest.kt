// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection.CREDIT
import com.itoolverse.sabsorted.parser.MoneyDirection.DEBIT
import com.itoolverse.sabsorted.parser.SenderKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MovementDoubtsTest {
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
        still("khaate me Rs 500, Imran ne bheje", "खाते में ₹500, आशा ने भेजे")
        moves(CREDIT, "aapke khaate me Rs 500 aa gaye, Imran ne bheje")
        moves(DEBIT, "khaate se Rs 500 aap ne bheje")
    }

    @Test
    fun `a payment that will be made moved nothing`() {
        still("आपके खाते से ₹500 डेबिट किया जाएगा", "khaate se Rs 500 debit kiya jayega")
    }

    @Test
    fun `a denial near the movement word stops it`() {
        still(
            "Rs 500 not debited from a/c",
            "a/c XX4821 was never charged Rs 500",
            "Rs 500 wasn't debited from a/c",
            "Rs 500 isn’t credited to a/c",
            "खाते से ₹500 नहीं कटे",
            "khaate se Rs 500 nahi kate hain",
            "khaate se Rs 500 nahin kata",
            "खाते से ₹500 कटे नहीं",
        )
        moves(
            DEBIT,
            "Rs 500 debited, not you? Call. a/c XX4821",
            "Rs 500 debited from a/c XX4821. Not done by you?",
            "Not one two three four Rs 500 debited a/c",
        )
    }

    @Test
    fun `what may be or happens on a condition moved nothing`() {
        val before = listOf("can be", "shall be", "may be", "should be")
        still(*before.map { "a/c: Rs 500 $it debited" }.toTypedArray())
        still(
            "खाते में ₹500 जमा करने पर",
            "khaate me Rs 500 jama karne par",
            "khaate se Rs 500 debit hone par",
            "खाते से ₹500 डेबिट होने पर",
        )
    }

    @Test
    fun `a person talking anywhere in the sentence, or asking, moves nothing`() {
        still(
            "mene account me Rs 500 bheje",
            "mai ne account me Rs 500 bheje",
            "main ne account me Rs 500 bheje",
            "मैने खाते में ₹500 भेजे",
            "Rs 500 paid from the account, I think",
            "Rs 500 paid by card, we are done",
            "Rs 500 account se kata kya?",
            "Was Rs 500 debited from your account? Tell me",
            sender = SenderKind.PHONE_NUMBER,
        )
        moves(DEBIT, "Was it you? Rs 500 debited from a/c", sender = SenderKind.PHONE_NUMBER)
        moves(DEBIT, "Rs 500 debited from a/c XX4821?", "I see Rs 500 debited from a/c")
    }

    @Test
    fun `a request of or for an amount that was received is no money`() {
        still(
            "Your withdrawal request of Rs 500 received. Amount will reach your bank soon",
            "We have your redemption request of Rs 5,000 received for a/c XX4821",
            "Your request for Rs 500 received. a/c XX4821",
        )
        moves(
            CREDIT,
            "As per your request, Rs 500 received in a/c XX4821",
            "As per your request, payment of Rs 500 received in a/c XX4821",
            "Your request has been processed and a sum of Rs 500 received in a/c XX4821",
        )
    }
}
