// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Phrases

// The movement words of RULE-27, and the words that decide where one of them is read as such.

internal val DEBIT_WORDS =
    Phrases(
        "debited",
        "spent",
        "withdrawn",
        "deducted",
        "paid",
        "transferred",
        "swiped",
        "charged",
        "डेबिट",
        "debit {hua}",
        "debit ho {gaya}",
        "कट{past}",
        "कट {gaya}",
        "kata",
        "kati",
        "kate hain",
        "kat {gaya}",
        "निकाल{past}",
        "nikal{past}",
        "nikaal{past}",
        "भेज{past}",
        "bhej{past}",
        "भुगतान किया",
        "भुगतान {hua}",
        "taken out",
        "gave out",
        "cut {gaya}",
        "cut ho {gaya}",
        "कट हो {gaya}",
        "काट लिए {gaya}",
        "काट लिया {gaya}",
        "काटे {gaya}",
        "kaat liye {gaya}",
        "kaat liya {gaya}",
        "kaate {gaya}",
        "debit kiya {gaya}",
        "debit kar diya",
        "भुगतान कर दिया",
    )

// Words that a person also uses for their own cash.
internal val BANK_DEBIT_WORDS =
    Phrases(
        "nikl{past}",
        "निकल{past}",
        "transfer {hua}",
        "transfer ho {gaya}",
        "ट्रांसफर {hua}",
        "ट्रांसफर हो {gaya}",
    )

// Also how adverts speak of spending.
internal val SPEND_WORDS = Phrases("kharch", "kharcha", "खर्च")

internal val CREDIT_WORDS =
    Phrases(
        "credited",
        "received",
        "deposited",
        "क्रेडिट",
        "credit {hua}",
        "credit ho {gaya}",
        "जमा",
        "jama",
        "प्राप्त",
        "मिल{past}",
        "mila",
        "mili",
        "mile hain",
        "landed in",
        "credit kiya {gaya}",
        "credit kar diya",
    )
internal val CAME_IN = Phrases("aa {gaya}", "आ {gaya}")
internal val IN = setOf("me", "mein", "में")
internal const val IN_REACH = 4

internal val SENT = Phrases("sent")

// `क्रेडिट कार्ड` names a card and moves nothing.
internal val CARD_NOUNS = Phrases("डेबिट कार्ड", "क्रेडिट कार्ड", "क्रेडिट लिमिट", "क्रेडिट स्कोर")

internal val MONEY_IN = Phrases("money in")
internal val MONEY_OUT = Phrases("money out")
internal val TRANSACTION_OF = Phrases("txn of", "transaction of")
internal val WITHDRAWAL = Phrases("withdrawal", "wdl")
internal val NOT_WITHDRAWN = setOf("limit", "charge", "charges", "fee", "request")
internal val PURCHASE = Phrases("purchase")
internal val ADVERT_BEFORE = setOf("on", "every", "next", "first", "minimum", "your")
internal val PURCHASE_LINKS = setOf("of", "for")
internal val TAKEN = Phrases("taken")
internal val FROM_YOUR = Phrases("from your")
internal val WENT_THROUGH = Phrases("went through")
internal val TRANSFER = Phrases("transfer")
internal val USING = Phrases("using")
internal val USED = Phrases("use {hua}")
internal val CARD = Phrases("card", "कार्ड")
internal const val CARD_AFTER_USING = 4

// A sentence with one of these is selling something, not reporting it.
internal val SELLING_TALK =
    Phrases(
        "off",
        "get",
        "gets",
        "offer",
        "offers",
        "cashback",
        "win",
        "wins",
        "gift",
        "save",
        "enjoy",
        "or more",
        "bachayein",
        "बचाएं",
        "discount",
        "discounts",
        "% back",
        "and above",
        "or above",
    )

// With the card named by its number, only these still make a sentence an advert.
internal val REWARD_TALK =
    Phrases("off", "get", "gets", "offer", "offers", "cashback", "discount", "discounts", "to win")
internal val PERCENTAGE = Phrases("%")
internal val MAKE_A_PURCHASE = Phrases("make a purchase")
