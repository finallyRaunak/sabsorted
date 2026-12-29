// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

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
    )
private val CONDITIONS = Phrases("if", "in case", "अगर", "यदि", "agar")
private val NOT_YET = Phrases("will be", "to be", "would be")

/**
 * RULE-29. With a [movement] already counted, a refund that `will be` made is only a promise in
 * its tail, and the message stays a movement.
 */
internal fun findRefund(
    text: MessageText,
    movement: Movement?,
): Match? {
    val words = REFUND_WORDS.all(text)
    val underWay = words.isNotEmpty() && (text.words.any { it.amount != null } || PROGRESS_WORDS.isIn(text))
    if (!underWay) return null
    val conditions = HashMap<Int, Int>()
    for (condition in CONDITIONS.all(text)) {
        conditions.putIfAbsent(text.words[condition.first].sentence, condition.first)
    }
    val promises = if (movement == null) emptySet() else NOT_YET.all(text).map { it.last }.toSet()
    return words.firstOrNull { refund ->
        val sentence = text.words[refund.first].sentence
        val conditional = (conditions[sentence] ?: refund.first) < refund.first
        val followedByIf = text.words.getOrNull(refund.last + 1)?.text == "if"
        val promised =
            (refund.first - NOT_YET_REACH - 1 until refund.first).any {
                it in promises && text.words[it].sentence == sentence
            }
        !conditional && !followedByIf && !promised
    }
}
