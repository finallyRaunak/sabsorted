// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.money.isAccountNumber
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// RULE-33.
private const val FREE_REACH = 4

private val ENOUGH_ALONE =
    Phrases(
        "% off",
        "discount",
        "cashback",
        "कैशबैक",
        "coupon",
        "promo code",
        "buy 1 get 1",
        "for the price of",
        "flat ₹ off",
        "₹ flat off",
        "flat ₹ instant off",
        "free trial",
        "pre-approved",
        "डिस्काउंट",
        "कूपन",
    )
private val FREE = Phrases("free", "फ्री", "मुफ़्त", "muft")
private val GETTING = Phrases("get", "buy", "पाएं", "पाओ", "पाइए", "paayein", "payein", "pao")
private val NEEDS_SIGNAL = Phrases("use code", "offer", "sale", "deal", "ऑफ़र", "सेल", "डील", "छूट", "chhoot", "chhut")
private val SIGNALS =
    Phrases(
        "%",
        "₹",
        "coupon",
        "कूपन",
        "abhi khareed~",
        "abhi kharid~",
        "apply now",
        "shop now",
        "buy now",
        "last day",
        "ends today",
        "today only",
        "limited period",
        "valid till",
        "अभी खरीद~",
        "आज आखिरी दिन",
        "aaj aakhri din",
    )

// Jobs and land, where `offer` and `sale` sell nothing to the reader.
private val OTHER_SENSES =
    Phrases("offer letter", "job offer", "offer you the", "sale deed", "offer code", "ऑफ़र लेटर", "सेल डीड")

/** Words that are another sense only when one of [objects] follows soon after. */
private class SenseBefore(
    val words: Phrases,
    val objects: Set<String>,
)

private val SENSES_BEFORE =
    listOf(
        SenseBefore(
            Phrases("offer you a", "offer a"),
            setOf("job", "position", "role", "salary", "seat", "admission"),
        ),
        SenseBefore(Phrases("sale of"), setOf("plot", "flat", "house", "property", "land", "shares", "units")),
    )
private const val OBJECT_REACH = 3

// `feel free` and `toll free` give nothing away.
private val NOT_A_GIFT = setOf("feel", "toll")
private val PERIODS = setOf("day", "days", "month", "months")

// The places of the number and the period after `free`, as in `free for 30 days`.
private const val COUNT_AT = 2
private const val PERIOD_AT = 3

// A payment that failed, or a loan paid out, is news of the reader's money and never an offer.
private val FAILURES =
    Phrases(
        "failed",
        "fail",
        "declined",
        "bounced",
        "rejected",
        "unsuccessful",
        "returned unpaid",
        "not successful",
        "could not be processed",
        "could not be placed",
        "was not done",
        "नहीं हो सका",
        "नहीं हो सकी",
        "nahi ho saka",
        "nahi ho saki",
        "nahin ho saka",
        "nahin ho paya",
        "nahin ho payi",
        "nahin hua",
        "not processed",
        "could not be completed",
        "failure",
        "did not go through",
        "didn't go through",
        "dishonoured",
        "dishonored",
        "nahi ho paya",
        "nahi ho payi",
        "nahi ho paye",
        "नहीं हो पाया",
        "नहीं हो पाई",
        "नहीं हो पाए",
        "nahi hua",
        "नहीं हुआ",
        "असफल",
        "विफल",
        "अस्वीकार",
        "फेल",
    )
private val PAYMENTS =
    Phrases(
        "payment",
        "transaction",
        "txn",
        "upi",
        "cheque",
        "debit",
        "transfer",
        "mandate",
        "भुगतान",
        "लेनदेन",
        "चेक",
        "recharge",
        "रिचार्ज",
        "bill",
        "बिल",
        "booking",
        "बुकिंग",
        "order",
        "ऑर्डर",
        "emi",
        "autopay",
        "auto pay",
        "sip",
        "premium",
        "पेमेंट",
        "ट्रांजैक्शन",
        "refund",
    )
private val PAID_OUT = Phrases("disbursed", "sanctioned")

internal fun findOffer(text: MessageText): Match? = if (isAboutMoneyOwned(text)) null else offerWording(text)

/** The offer words alone, also in a message about money that failed: they still advertise. */
internal fun offerWording(text: MessageText): Match? =
    ENOUGH_ALONE.first(text)
        ?: spacedPercentOff(text)
        ?: freeForAPeriod(text)
        ?: free(text)
        ?: withSignal(text)

private fun isAboutMoneyOwned(text: MessageText): Boolean {
    val failed = FAILURES.isIn(text) && PAYMENTS.isIn(text)
    return failed || (PAID_OUT.isIn(text) && text.words.indices.any { isAccountNumber(text.words, it) })
}

// `50 % off`, where the space keeps the sign out of the number.
private fun spacedPercentOff(text: MessageText): Match? =
    (1 until text.words.size)
        .firstOrNull {
            text.words[it].text == "off" &&
                text.words[it - 1].text.all { char -> char.isDigit() || char == '.' } &&
                text.between(it - 1, it).trim() == "%"
        }?.let { Match(it - 1, it) }

private fun gifts(text: MessageText): List<Match> =
    FREE.all(text).filterNot { text.words.getOrNull(it.first - 1)?.text in NOT_A_GIFT }

private fun freeForAPeriod(text: MessageText): Match? =
    gifts(text).firstNotNullOfOrNull { gift ->
        fun word(at: Int) = text.words.getOrNull(at)?.text
        val period =
            word(gift.last + 1) == "for" &&
                word(gift.last + COUNT_AT)?.all { it.isDigit() } == true &&
                word(gift.last + PERIOD_AT) in PERIODS
        if (period) Match(gift.first, gift.last + PERIOD_AT) else null
    }

private fun free(text: MessageText): Match? =
    nearestPair(gifts(text), GETTING.all(text))
        ?.takeIf { it.apart <= FREE_REACH && sameSentence(text, it) }
        ?.let { quoted(text, it) }

private fun withSignal(text: MessageText): Match? {
    val excluded = otherSenses(text)
    val words = NEEDS_SIGNAL.all(text).filterNot { it.first in excluded }
    // The word that names the offer is what is quoted, so it is the second of the pair.
    return nearestPair(SIGNALS.all(text), words)?.let { quoted(text, it) }
}

// The words of the message that are used in another sense.
private fun otherSenses(text: MessageText): Set<Int> {
    val fixed = OTHER_SENSES.all(text).flatMap { it.first..it.last }
    val byObject =
        SENSES_BEFORE.flatMap { sense ->
            sense.words
                .all(text)
                .filter { match -> hasObject(text, match, sense.objects) }
                .map { it.first }
        }
    return (fixed + byObject).toSet()
}

// The object is read on in the same phrase: a comma or a new sentence parts it from the offer.
private fun hasObject(
    text: MessageText,
    offer: Match,
    objects: Set<String>,
): Boolean =
    (offer.last + 1..minOf(offer.last + OBJECT_REACH, text.words.lastIndex))
        .asSequence()
        .takeWhile { at ->
            text.words[at].sentence == text.words[at - 1].sentence && ',' !in text.between(at - 1, at)
        }.any { at ->
            // `flat Rs 500` is a price cut and no home.
            val word = text.words[at].text
            word in objects && !(word == "flat" && text.words.getOrNull(at + 1)?.amount != null)
        }
