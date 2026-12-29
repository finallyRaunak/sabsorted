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
    Phrases("refund", "refunded", "reversal", "reversed", "रिफंड", "पैसे वापस", "paise wapas", "paisa wapas")
private val PROGRESS_WORDS =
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
        "failed",
        "rejected",
        "declined",
    )
private val CONDITIONS = Phrases("if", "in case", "अगर", "यदि", "agar")
private val AUXILIARIES = setOf("will", "to", "would")

// Said before a refund, these offer or deny one; said after it, they speak of refunds in general.
private val ONLY_TALK_BEFORE = setOf("no", "non", "not", "100%", "full", "easy", "get")
private val ONLY_TALK_AFTER = Phrases("policy", "queries", "query", "related", "on cancellation")
private val DAYS = setOf("day", "days")
private const val TALK_REACH = 2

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
    val progress = if (words.isEmpty()) emptyList() else PROGRESS_WORDS.all(text)
    val underWay = words.isNotEmpty() && (progress.isNotEmpty() || text.words.any { it.amount != null })
    if (!underWay) return null
    val conditions = conditionStarts(text)
    val doneAt = progress.groupBy { text.words[it.first].sentence }.mapValues { (_, hits) -> hits.last().first }
    val offered = findOffer(text) != null
    return words.firstOrNull { refund ->
        val sentence = text.words[refund.first].sentence
        val conditional = (conditions[sentence] ?: refund.first) < refund.first
        val followedByIf = text.words.getOrNull(refund.last + 1)?.text == "if"
        val done = (doneAt[sentence] ?: refund.first) > refund.last
        !conditional &&
            !followedByIf &&
            !(movement != null && isPromised(text, refund)) &&
            !(!done && isTalkedAbout(text, refund)) &&
            !isGeneralTalk(text, refund, offered)
    }
}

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

    fun word(at: Int) =
        text.words
            .getOrNull(at)
            ?.takeIf { it.sentence == sentence }
            ?.text
    return (refund.first - NOT_YET_REACH until refund.first).any { be ->
        word(be) == "be" && (word(be - 1) in AUXILIARIES || word(be - 2) in AUXILIARIES)
    }
}

private fun isTalkedAbout(
    text: MessageText,
    refund: Match,
): Boolean =
    (refund.first - TALK_REACH until refund.first).any {
        val word = text.words.getOrNull(it)
        word != null && word.sentence == text.words[refund.first].sentence && word.text in ONLY_TALK_BEFORE
    }

private fun isGeneralTalk(
    text: MessageText,
    refund: Match,
    offered: Boolean,
): Boolean {
    val next = refund.last + 1
    val sentence = text.words[refund.first].sentence

    fun word(at: Int) =
        text.words
            .getOrNull(at)
            ?.takeIf { it.sentence == sentence }
            ?.text
    if (word(next) == null) return false
    val withinDays =
        word(next) == "within" && word(next + 1)?.all { it.isDigit() } == true && word(next + 2) in DAYS
    return ONLY_TALK_AFTER.at(text, next) != null || (offered && withinDays)
}
