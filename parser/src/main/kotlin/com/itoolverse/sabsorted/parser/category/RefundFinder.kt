// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.money.Movement
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

private const val NOT_YET_REACH = 4

private val REFUND_WORDS =
    Phrases(
        "refund",
        "refunded",
        "reversal",
        "reversed",
        "रिफंड",
        "पैसे वापस",
        "पैसा वापस",
        "paise wapas",
        "paisa wapas",
        "paise vapas",
        "paisa vapas",
    )
private val DONE_WORDS =
    Phrases(
        "initiated",
        "processed",
        "complete",
        "completed",
        "issued",
        "credited",
        "शुरू",
        "जमा",
        "हो {gaya}",
        "shuru",
        "ho {gaya}",
        "jama",
    )

// A refund that failed is news of one too, but no proof that one was made.
private val UNDONE_WORDS = Phrases("failed", "rejected", "declined")
private val CONDITIONS = Phrases("if", "in case", "अगर", "यदि", "agar")
private val AUXILIARIES = setOf("will", "to", "would")

// Said before a refund these deny it. Beside an offer, the second list only advertises one.
private val DENIALS = setOf("no", "non", "not")
private val BOASTS = setOf("full", "get", "easy", "100%")

// `Order no 4821` numbers something and denies nothing.
private val NUMBERED =
    setOf("order", "ref", "reference", "booking", "txn", "transaction", "complaint", "request", "ticket") +
        setOf("invoice", "bill")

// Said after a refund, these speak of refunds in general: the first always, the second until one is done.
private val RULES_AFTER = Phrases("policy", "queries", "query", "guarantee", "गारंटी")
private val TOPICS_AFTER = Phrases("related", "on cancellation")
private val DAYS = setOf("day", "days")
private const val BEFORE_REACH = 2

/**
 * RULE-29. With a [movement] already counted, a refund that `will be` made is only a promise in
 * its tail, and the message stays a movement.
 */
internal fun findRefund(
    text: MessageText,
    movement: Movement?,
    sender: SenderKind,
): Match? {
    // A person who writes of a refund is asking or telling, and their message stays theirs.
    val words = if (sender == SenderKind.PHONE_NUMBER) emptyList() else REFUND_WORDS.all(text)
    if (words.isEmpty() || !isUnderWay(text)) return null
    val conditions = conditionStarts(text)
    val doneIn = DONE_WORDS.all(text).map { text.words[it.first].sentence }.toSet()
    val offered = offerWording(text) != null
    return words.firstOrNull { refund ->
        val sentence = text.words[refund.first].sentence
        val conditional = (conditions[sentence] ?: refund.first) < refund.first
        val followedByIf = text.words.getOrNull(refund.last + 1)?.text == "if"
        val done = sentence in doneIn
        val boast = offered && !done && isBoasted(text, refund)
        !conditional &&
            !followedByIf &&
            !(movement != null && isPromised(text, refund)) &&
            !isDenied(text, refund) &&
            !boast &&
            !isGeneralTalk(text, refund, offered, done)
    }
}

private fun isUnderWay(text: MessageText): Boolean =
    text.words.any { it.amount != null } || DONE_WORDS.isIn(text) || UNDONE_WORDS.isIn(text)

// The first condition word of each sentence that has one.
private fun conditionStarts(text: MessageText): Map<Int, Int> {
    val starts = HashMap<Int, Int>()
    for (condition in CONDITIONS.all(text)) {
        starts.putIfAbsent(text.words[condition.first].sentence, condition.first)
    }
    return starts
}

// `will be`, also around one adverb: `will automatically be`.
private fun isPromised(
    text: MessageText,
    refund: Match,
): Boolean {
    val sentence = text.words[refund.first].sentence
    return (refund.first - NOT_YET_REACH until refund.first).any { be ->
        wordIn(text, sentence, be) == "be" &&
            (wordIn(text, sentence, be - 1) in AUXILIARIES || wordIn(text, sentence, be - 2) in AUXILIARIES)
    }
}

// The word at [at], if it is in [sentence].
private fun wordIn(
    text: MessageText,
    sentence: Int,
    at: Int,
): String? =
    text.words
        .getOrNull(at)
        ?.takeIf { it.sentence == sentence }
        ?.text

private fun isDenied(
    text: MessageText,
    refund: Match,
): Boolean {
    val sentence = text.words[refund.first].sentence
    return (refund.first - BEFORE_REACH until refund.first).any {
        val word = wordIn(text, sentence, it)
        word in DENIALS && !(word == "no" && isNumberLabel(text, it))
    }
}

// The number follows `no`, or the word it numbers stands right before it, in the same phrase.
private fun isNumberLabel(
    text: MessageText,
    no: Int,
): Boolean {
    val sentence = text.words[no].sentence
    val numberNext = wordIn(text, sentence, no + 1)?.any { it.isDigit() } == true
    return numberNext || (wordIn(text, sentence, no - 1) in NUMBERED && ',' !in text.between(no - 1, no))
}

private fun isBoasted(
    text: MessageText,
    refund: Match,
): Boolean {
    val sentence = text.words[refund.first].sentence
    return (refund.first - BEFORE_REACH until refund.first).any { wordIn(text, sentence, it) in BOASTS }
}

private fun isGeneralTalk(
    text: MessageText,
    refund: Match,
    offered: Boolean,
    done: Boolean,
): Boolean {
    val next = refund.last + 1
    val sentence = text.words[refund.first].sentence
    if (wordIn(text, sentence, next) == null) return false
    val withinDays =
        wordIn(text, sentence, next) == "within" &&
            wordIn(text, sentence, next + 1)?.all { it.isDigit() } == true &&
            wordIn(text, sentence, next + 2) in DAYS
    val topic = TOPICS_AFTER.at(text, next) != null || (offered && withinDays)
    return RULES_AFTER.at(text, next) != null || (!done && topic)
}
