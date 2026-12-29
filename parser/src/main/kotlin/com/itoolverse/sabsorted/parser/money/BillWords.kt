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
    )

// `no dues` says that nothing is owed.
internal val DUE_NOUNS = setOf("due", "dues")

internal val NOTHING = setOf("no", "nil", "zero")
internal val EXPIRY_WORDS = Phrases("expires", "expiring", "ends soon")
internal val OFFER_WORDS = Phrases("offer", "offers", "sale", "sales", "discount", "discounts", "ऑफ़र")

// A person says their own pack is over; nothing is asked of the reader.
internal val ALREADY_OVER = Phrases("khatam ho {gaya}", "खत्म हो {gaya}")

internal val AT_THE_DOOR = Phrases("cash on delivery", "cod", "pay on delivery", "payable on delivery")

// In this order when two bill words are as near.
internal val BILL_WORDS =
    listOf(
        BillKind.INSTALMENT to Phrases("emi", "instalment", "installment", "kist", "किस्त"),
        BillKind.CARD to Phrases("card"),
        BillKind.RECHARGE to Phrases("recharge", "plan", "रिचार्ज"),
        BillKind.FEE to Phrases("fee", "fees", "फ़ीस"),
        BillKind.BILL to Phrases("bill", "बिल"),
        BillKind.OTHER to Phrases("premium", "loan", "subscription", "mandate", "rent", "tax", "प्रीमियम"),
    )
internal val HINDI_CARD = Phrases("कार्ड")
internal val OWED = Phrases("बकाया", "देय")

// An advert to borrow or buy asks for nothing that is owed.
internal val ADVERT = Phrases("apply now", "apply karein", "अभी अप्लाई", "pre-approved")

internal val LOAN_OF = Phrases("loan of")
internal val LOAN_UP_TO = Phrases("loan up to", "loan upto", "loan of up to")
internal val FOR_YOU = Phrases("for you")

// These say that a bill was made, so a date beside them is not when it is due.
internal val MADE_WORDS = Phrases("bill generated", "bill is ready", "bill ban {gaya}", "बिल बन {gaya}")
