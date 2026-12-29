// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The threat words of SCAM-1, and when one is a threat to come rather than news, a request or a denial.

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

private val STOPPED = Phrases("blocked", "suspended", "deactivated", "frozen", "ब्लॉक", "block ho")
private val EXPIRED = Phrases("expire", "expired")
private const val STOPPED_REACH = 5
private val CLOSED = Phrases("बंद हो", "बंद कर", "बंद {hoga}", "बंद {wala}", "band ho", "band {hoga}", "band {wala}")
private const val CLOSED_REACH = 3

// English says when in the words before; the Hindi and Hinglish forms say it themselves.
private val ENGLISH = setOf("blocked", "suspended", "deactivated", "frozen", "expire", "expired")
private val EXPIRY = setOf("expire", "expired")
private val NOW =
    Phrases("is", "are", "will be", "will get", "has been", "to be", "being", "gets", "today", "आज", "aaj")
private val NOW_FOR_EXPIRY = Phrases("will", "has")
private val TODAY = Phrases("today")
private val PAST = setOf("was", "were", "earlier", "था", "थी", "थे", "tha", "thi")
private val RESTORED = Phrases("now active", "active again")
private val LOST = Phrases("if you lose", "if lost", "lost", "stolen")

// `get my card blocked` asks for a block.
private val ASKING_FOR = setOf("get", "have", "getting")
private const val ASKING_REACH = 4

// `not yet been blocked`, `ब्लॉक नहीं`: a denial is no threat, but `नहीं तो` means `or else`.
private val DENIALS = setOf("not", "never")
private val MAY_STAND_BETWEEN = setOf("be", "been", "being", "get", "yet")
private val DENIALS_AFTER = setOf("नहीं", "nahi", "nahin", "मत", "mat")
private val OR_ELSE = setOf("तो", "to", "toh")

/** Whether a threat to come follows the thing at [at] in its sentence. */
internal fun isThreatened(
    text: MessageText,
    at: Int,
): Boolean {
    fun follows(
        phrases: Phrases,
        reach: Int,
    ) = (at + 1..at + reach + 1).any {
        val found = phrases.at(text, it)
        found != null && text.words[it].sentence == text.words[at].sentence && isToCome(text, at, found)
    }
    return follows(STOPPED, STOPPED_REACH) ||
        follows(CLOSED, CLOSED_REACH) ||
        (text.words[at].text == "kyc" && follows(EXPIRED, STOPPED_REACH))
}

private fun isToCome(
    text: MessageText,
    thing: Int,
    threat: Match,
): Boolean =
    !isDenied(text, threat) &&
        !isNewsOfThePast(text, threat) &&
        !isAskedFor(text, threat) &&
        LOST.all(text).none { it.first < threat.first } &&
        saysWhen(text, thing, threat)

private fun isNewsOfThePast(
    text: MessageText,
    threat: Match,
): Boolean {
    val sentence = text.words[threat.first].sentence
    return RESTORED.isIn(text) || text.words.any { it.sentence == sentence && it.text in PAST }
}

private fun isAskedFor(
    text: MessageText,
    threat: Match,
): Boolean =
    (threat.first - ASKING_REACH - 1 until threat.first).any { at ->
        val word = wordIn(text, at, threat.first)
        // `will get blocked` and `have been blocked` ask for nothing.
        word in ASKING_FOR &&
            wordIn(text, at + 1, threat.first) != "been" &&
            !(at == threat.first - 1 && wordIn(text, at - 1, threat.first) == "will")
    }

private fun saysWhen(
    text: MessageText,
    thing: Int,
    threat: Match,
): Boolean {
    val word = text.words[threat.first].text
    if (word !in ENGLISH || threat.first == thing + 1) return true
    val between = thing + 1 until threat.first

    fun holds(phrases: Phrases) = between.any { at -> phrases.at(text, at)?.let { it.last < threat.first } == true }
    val sentence = text.words[threat.first].sentence
    return holds(NOW) ||
        (word in EXPIRY && holds(NOW_FOR_EXPIRY)) ||
        TODAY.all(text).any { text.words[it.first].sentence == sentence }
}

/** Whether `not` or the like is said of the threat word itself. */
internal fun isDenied(
    text: MessageText,
    threat: Match,
): Boolean {
    var at = threat.first - 1
    while (wordIn(text, at, threat.first) in MAY_STAND_BETWEEN) at--
    val before = wordIn(text, at, threat.first)
    val after = wordIn(text, threat.last + 1, threat.first)
    return (before != null && (before in DENIALS || before.endsWith("n't"))) ||
        (after in DENIALS_AFTER && wordIn(text, threat.last + 2, threat.first) !in OR_ELSE)
}

// The word at [at] when it is in the sentence of the word at [of].
private fun wordIn(
    text: MessageText,
    at: Int,
    of: Int,
): String? =
    text.words
        .getOrNull(at)
        ?.takeIf { it.sentence == text.words[of].sentence }
        ?.text

/** A threat word of SCAM-1 anywhere in the text that is not denied, for the sender warning. */
internal fun hasThreatWord(text: MessageText): Boolean {
    fun said(phrases: Phrases) = phrases.all(text).any { !isDenied(text, it) }
    return said(STOPPED) || said(CLOSED) || (said(EXPIRED) && text.words.any { it.text == "kyc" })
}
