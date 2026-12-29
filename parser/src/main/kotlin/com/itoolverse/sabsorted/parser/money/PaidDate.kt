// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename") // Named for the finding.

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.DateHit
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// Whether a date is the day money was already paid, which is no deadline.

// `will be auto debited` is still to come.
private const val NOT_DONE_REACH = 2
private val NOT_DONE = setOf("be", "being", "not", "get", "gets")

// These tell of money received, so they count before `ko` too.
internal val RECEIVED =
    Phrases(
        "received",
        "credited",
        "processed",
        "made",
        "done",
        "mila",
        "jama",
        "ho gaya",
        "ho gayi",
        "ho gaye",
        "mil gaya",
        "mil gayi",
        "mil gaye",
        "मिला",
        "प्राप्त",
        "जमा",
        "हो गया",
        "हो गई",
        "हो गए",
        "मिल गया",
        "मिल गई",
        "मिल गए",
    )

// Before `ko` these may be still to come: `10-12 ko debit hoga`.
internal val SPENT = Phrases("paid", "debited", "recharged", "successful")

// `जमा करें` asks for money, and `jama hoga` is still to come.
private val ASKS_OR_WILL =
    (
        "karein karen kare karna karne karo kijiye karaye hoga hogi honge jayega jayegi " +
            "करें करे करना करने करो कीजिए कराएं होगा होगी होंगे जाएगा जाएगी"
    ).split(" ").toSet()

// `jama kar dein` asks too; `kar diya` does not.
private val DO = setOf("kar", "कर")
private val GIVE = setOf("de", "den", "dein", "dijiye", "दें", "दे", "दीजिए")

// `payment of Rs 500 on 5 Dec` tells of a payment, unless the sentence asks for one or it is to come.
private val PAYMENT_ON = Phrases("payment of ₹ on")
private val NOT_YET =
    Phrases("will", "make", "please", "pay", "schedule~", "upcoming", "pending", "failed", "declined", "not")
private val DUE_AFTER = setOf("due", "is", "to")
private val DUE_WORD = setOf("due", "देय")

private val DATE_INTRO =
    Phrases("last date", "pay by", "payable by", "expires", "expiring", "देय", "अंतिम तिथि", "तक", "tak")

// What may stand between `due` and its date when money was already paid.
private val DUE_TO_DATE = setOf("on", "by", "date", "is")
private val AFTER_DATE = setOf("को", "ko")

// `successful on 8 Dec`, `4 Dec को प्राप्त`. Words between them that bring in a date make it a deadline
// after all: `post paid bill is due on 15 Dec`.
internal fun isWhenPaid(
    text: MessageText,
    hit: DateHit,
): Boolean {
    val on = wordAt(text, hit.words.first - 1) == "on"
    val ko = wordAt(text, hit.words.last + 1) in AFTER_DATE
    val clause = text.clause(hit.words.first, hit.words.last)
    // `18 Dec ko due hai`: what is due after the date, with no receipt after it, is still owed.
    val owed = ko && isStillDue(text, hit.words.last + 2..clause.last)
    return (on || ko) &&
        !owed &&
        (isPaymentOn(text, hit) || clause.any { isPaidWord(text, it, on) && !isBroughtIn(text, it, hit.words.first) })
}

private fun isStillDue(
    text: MessageText,
    after: IntRange,
): Boolean {
    val due = after.firstOrNull { text.words[it].text in DUE_WORD } ?: return false
    return (due..after.last).none { RECEIVED.at(text, it) != null }
}

// Whether the word at [at] says the money has moved.
private fun isPaidWord(
    text: MessageText,
    at: Int,
    beforeOn: Boolean,
): Boolean {
    val match = RECEIVED.at(text, at) ?: SPENT.at(text, at).takeIf { beforeOn } ?: return false
    val before = (at - NOT_DONE_REACH until at).mapNotNull { wordAt(text, it) }
    val next = wordAt(text, match.last + 1)
    val asked = next in ASKS_OR_WILL || (next in DO && wordAt(text, match.last + 2) in GIVE)
    return before.none { it in NOT_DONE } && !asked
}

private fun isPaymentOn(
    text: MessageText,
    hit: DateHit,
): Boolean {
    val first = hit.words.first
    val told = PAYMENT_ON.all(text).any { it.last == first - 1 }
    val sentence = text.words[first].sentence
    return told &&
        NOT_YET.all(text).none { text.words[it.first].sentence == sentence } &&
        (hit.words.last + 1..hit.words.last + 2).none { wordAt(text, it) in DUE_AFTER }
}

// Whether the words between the paid word at [paid] and the date at [date] make the date a deadline.
private fun isBroughtIn(
    text: MessageText,
    paid: Int,
    date: Int,
): Boolean {
    val between = minOf(paid, date)..maxOf(paid, date)
    if (DATE_INTRO.all(text).any { it.first in between }) return true
    return between.any { at ->
        // After the paid word, `due` counts only next to the date and not as what was paid towards.
        val pointsAtDate =
            paid > date ||
                (
                    (at + 1 until date).all { wordAt(text, it) in DUE_TO_DATE } &&
                        (paid until at).none { wordAt(text, it) == "towards" }
                )
        wordAt(text, at) == "due" && pointsAtDate
    }
}
