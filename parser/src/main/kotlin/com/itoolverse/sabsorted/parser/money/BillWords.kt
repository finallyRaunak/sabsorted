// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.BillKind
import com.itoolverse.sabsorted.parser.text.Phrases

// The words of RULE-28.

internal val DUE_WORDS =
    Phrases(
        "due",
        "overdue",
        "outstanding",
        "last date",
        "pay by",
        "bill generated",
        "bill is ready",
        "bill ban {gaya}",
        "बिल बन {gaya}",
        "expires",
        "expiring",
        "ends soon",
        "recharge before",
        "will be debited",
        "auto-debit",
        "autopay",
        "डेबिट {hoga}",
        "debit {hoga}",
        "debit ho {jayega}",
        "कटेगा",
        "कटेगी",
        "कटेंगे",
        "katega",
        "katenge",
        "कट {jayega}",
        "kat {jayega}",
        "देय",
        "बकाया",
        "अंतिम तारीख",
        "आखिरी तारीख",
        "aakhri tareekh",
        "aakhri tarikh",
        "akhri tarikh",
        "समाप्त होने",
        "समाप्त {hoga}",
        "समाप्त हो {jayega}",
        "खत्म {hoga}",
        "खत्म हो",
        "खत्म होने",
        "khatam {hoga}",
        "khatam ho",
        "khatam hone",
        "due hai",
        "bhar {dein}",
        "भर {dein}",
        "kategi",
        "डेबिट किया {jayega}",
        "debit kiya {jayega}",
        "dues",
        "payable by",
        "payable on",
        "minimum due",
        "total due",
        "min due",
        "bakaya",
        "bakaaya",
        "अंतिम तिथि",
        "आखिरी तिथि",
        "antim tithi",
        "antim tareekh",
        "antim tarikh",
        "तक जमा {karein}",
        "तक जमा कर {dein}",
        "तक भुगतान {karein}",
        "tak jama {karein}",
        "tak jama kar {dein}",
        "tak bhugtan {karein}",
        "pay before",
        "to be paid before",
        "to be paid by",
        "scheduled to be debited",
        "will be auto debited",
        "ऑटो-डेबिट",
        "validity ends",
        "validity expires",
    )

// `no dues` says that nothing is owed.
internal val DUE_NOUNS = setOf("due", "dues")

// `बकाया नहीं है`: these are denied by the word after them.
internal val DENIED_AFTER = setOf("बकाया", "देय", "bakaya", "bakaaya")
internal val DENYING = setOf("नहीं", "नही", "nahi", "nahin", "nhi")

// After an amount, `तक` means up to it: `₹500 तक जमा करें` offers and asks for nothing.
internal val UNTIL = setOf("तक", "tak")

// A recharge that went through says how long it lasts and asks for nothing.
internal val VALIDITY_WORDS = Phrases("validity ends", "validity expires")
internal val WENT_WELL =
    setOf("successful", "successfully", "done", "complete", "completed", "activated", "safal", "सफल")

// The words for paying, whole or as they begin, and how soon after `बकाया नहीं` one of them comes.
internal val PAYING_WORDS =
    "भर भरा भरी भरे भरें भरने भरना भरता भरती भरते भरिए bhar bhara bhari bhare bharne bharna bharein bharen"
        .split(" ")
        .toSet() + setOf("अदा", "अदायगी", "दिया", "दिये", "दिए", "pay")
internal val PAYING_STEMS = listOf("चुका", "जमा", "chuka", "jama")
internal const val PAYING_REACH = 3
internal val YOU = setOf("you", "u")

// From a phone number these are a person's words for what a friend owes.
internal val FRIENDS_OWE = setOf("bakaya", "bakaaya")

internal val NOTHING = setOf("no", "nil", "zero")

// `No payment is due`, `nothing is currently due`: what may stand between the denial and the due word.
internal const val DENIED_DUE_REACH = 6
internal val DENIERS = setOf("no", "nothing", "nil")
internal val DENIED_WITH =
    (
        "is are was be currently now presently yet pending outstanding payment payments amount amounts bill emi " +
            "premium instalment balance fee further additional minimum total other new such any due dues"
    ).split(" ").toSet()

// `Account no amount due`: `no` is short for number.
internal val NUMBERED = setOf("a/c", "account", "acct", "card", "consumer", "loan", "policy", "ref", "bill", "ca", "k")

// `koi payment due nahi hai`, `कोई बकाया राशि नहीं है`.
internal val DUE_DENIED_AFTER = setOf("due", "dues")
internal val SAID_OF_IT = setOf("hai", "h", "hain", "है", "हैं")
internal val OWED_NOUNS = setOf("राशि", "रकम", "भुगतान", "amount", "payment")
internal val ANY = setOf("कोई", "koi")
internal val EXPIRY_WORDS = Phrases("expires", "expiring", "ends soon")
internal val OFFER_WORDS = Phrases("offer", "offers", "sale", "sales", "discount", "discounts", "ऑफ़र", "सेल")

// A person says their own pack is over; nothing is asked of the reader.
internal val ALREADY_OVER = Phrases("khatam ho {gaya}", "खत्म हो {gaya}")

internal val AT_THE_DOOR =
    Phrases("cash on delivery", "cod", "pay on delivery", "payable on delivery", "कैश ऑन डिलीवरी")

// In this order when two bill words are as near.
internal val BILL_WORDS =
    listOf(
        BillKind.INSTALMENT to Phrases("emi", "instalment", "installment", "kist", "kisht", "किस्त", "किश्त", "ईएमआई"),
        BillKind.CARD to Phrases("card"),
        BillKind.RECHARGE to Phrases("recharge", "plan", "रिचार्ज", "प्लान"),
        BillKind.FEE to Phrases("fee", "fees", "फ़ीस"),
        BillKind.BILL to Phrases("bill", "बिल"),
        BillKind.OTHER to
            Phrases(
                "premium",
                "loan",
                "subscription",
                "mandate",
                "rent",
                "tax",
                "प्रीमियम",
                "लोन",
                "किराया",
                "kiraya",
            ),
    )
internal val HINDI_CARD = Phrases("कार्ड")
internal val OWED = Phrases("बकाया", "देय")

// An advert to borrow or buy asks for nothing that is owed.
internal val ADVERT =
    Phrases(
        "apply now",
        "apply karein",
        "अभी अप्लाई",
        "अभी आवेदन करें",
        "pre-approved",
        "loan up to",
        "loan upto",
        "loan of up to",
    )

// The reader's own bill, which an advert in a later sentence leaves standing.
internal val OWN_BILL = Phrases("your", "aapka", "aapke", "aapki", "apka", "आपका", "आपके", "आपकी")

internal val LOAN_OF = Phrases("loan of")
internal val FOR_YOU = Phrases("for you")

// These say that a bill was made, so a date beside them is not when it is due.
internal val MADE_WORDS = Phrases("bill generated", "bill is ready", "bill ban {gaya}", "बिल बन {gaya}")

internal val LOAN_WORDS = Phrases("loan", "लोन")
internal val INSTALMENT_WORDS =
    Phrases("emi", "instalment", "installment", "repayment", "interest", "account", "kist", "kisht", "किस्त", "ईएमआई")
