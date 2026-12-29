// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// The words of a payment that failed, and where a message says so.

// One list for money and for offers: a payment that failed is neither.
internal val FAILURE_WORDS =
    Phrases(
        "failed",
        "declined",
        "unsuccessful",
        "not successful",
        "could not be processed",
        "not processed",
        "could not be placed",
        "could not be completed",
        "was not done",
        "विफल",
        "असफल",
        "अस्वीकृत",
        "अस्वीकार",
        "नहीं हो सका",
        "नहीं हो पाया",
        "nahi ho saka",
        "nahi ho paya",
        "फेल",
    )

// The same list, the words that ordinary talk of money that did move may hold too.
internal val TURNED_BACK_WORDS =
    Phrases(
        "fail",
        "failure",
        "bounced",
        "rejected",
        "returned unpaid",
        "dishonoured",
        "dishonored",
        "did not go through",
        "didn't go through",
        "nahi hua",
        "nahin hua",
        "नहीं हुआ",
        "नहीं हो सकी",
        "नहीं हो पाई",
        "नहीं हो पाए",
        "nahi ho saki",
        "nahin ho saka",
        "nahin ho paya",
        "nahin ho payi",
        "nahi ho payi",
        "nahi ho paye",
    )

// Only money reads these: a request moved nothing yet.
private val NOT_DONE = Phrases("requested", "fail ho", "fail {hua}")

// `agar aapse nahi hua`, `in case of failure`.
private val SUPPOSING = setOf("if", "case", "agar", "अगर", "yadi", "यदि")

internal class Failure(
    val match: Match,
    val turnedBack: Boolean,
)

// What gives a reason: `since your cheque bounced`, `due to`.
private val REASONS = setOf("as", "since", "because")

internal fun isReason(
    text: MessageText,
    index: Int,
): Boolean {
    val word = text.words[index].text
    return word in REASONS || (word == "due" && text.words.getOrNull(index + 1)?.text == "to")
}

// `as requested` is no failure, and neither is one that only may happen: `if failed`.
internal fun failuresBySentence(text: MessageText): Map<Int, List<Failure>> {
    val firstIf = firstOfSentences(text, setOf("if"))
    val firstSupposed = firstOfSentences(text, SUPPOSING)
    val plain = (FAILURE_WORDS.all(text) + NOT_DONE.all(text)).map { Failure(it, turnedBack = false) }
    val plainAt = plain.map { it.match.first }.toSet()
    val turned =
        TURNED_BACK_WORDS
            .all(text)
            .filterNot { it.first in plainAt }
            .filterNot { (firstSupposed[text.words[it.first].sentence] ?: it.first) < it.first }
            .filterNot { text.words.getOrNull(it.first - 1)?.text == "without" }
            .map { Failure(it, turnedBack = true) }
    return (plain + turned)
        .filterNot {
            val at = it.match.first
            text.words[at].text == "requested" && text.words.getOrNull(at - 1)?.text == "as"
        }.filterNot { (firstIf[text.words[it.match.first].sentence] ?: it.match.first) < it.match.first }
        // `was not done by you` asks about a payment that was made.
        .filterNot {
            text.words[it.match.last].text == "done" && text.words.getOrNull(it.match.last + 1)?.text == "by"
        }.sortedBy { it.match.first }
        .groupBy { text.words[it.match.first].sentence }
}

private fun firstOfSentences(
    text: MessageText,
    words: Set<String>,
): Map<Int, Int> {
    val first = HashMap<Int, Int>()
    text.words.forEachIndexed { index, word -> if (word.text in words) first.putIfAbsent(word.sentence, index) }
    return first
}
