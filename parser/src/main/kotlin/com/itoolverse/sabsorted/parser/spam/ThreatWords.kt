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
private val CLOSED =
    Phrases("बंद हो", "बंद कर", "बंद {hoga}", "बंद {wala}", "band ho", "band {hoga}", "band {wala}")

// Shopkeepers say these of a khata, so they count only with a link or KYC.
private val CLOSED_TO_COME = Phrases("band kar diya {jayega}", "band kar di {jayega}")
private val CLOSED_WITH_PROOF =
    Phrases("बंद कर दिया {jayega}", "बंद कर दी {jayega}", "बंद कर दिए {jayega}")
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
private val MAY_STAND_BETWEEN = setOf("be", "been", "being", "get", "yet", "currently", "actually")

// Read backwards from the threat word.
private val GOING_TO_BE = listOf("be", "to", "going")
private val DENIALS_AFTER = setOf("नहीं", "nahi", "nahin", "मत", "mat")
private val OR_ELSE = setOf("तो", "to", "toh")

/** The threats of one message. What the whole text says about them all is read once. */
internal class Threats(
    private val text: MessageText,
) {
    private val firstLost = LOST.first(text)?.first ?: text.words.size
    private val restored = RESTORED.isIn(text)
    private val past =
        text.words
            .filter { it.text in PAST }
            .map { it.sentence }
            .toSet()
    private val today = TODAY.all(text).map { text.words[it.first].sentence }.toSet()

    /** Whether a threat to come follows the thing at [at] in its sentence. [proven] by a link or KYC. */
    fun follows(
        at: Int,
        proven: Boolean,
    ): Boolean =
        follows(at, STOPPED, STOPPED_REACH) ||
            follows(at, CLOSED, CLOSED_REACH, unless = CLOSED_WITH_PROOF.takeUnless { proven }) ||
            (proven && follows(at, CLOSED_TO_COME, CLOSED_REACH)) ||
            (text.words[at].text == "kyc" && follows(at, EXPIRED, STOPPED_REACH))

    private fun follows(
        thing: Int,
        phrases: Phrases,
        reach: Int,
        unless: Phrases? = null,
    ): Boolean =
        (thing + 1..thing + reach + 1).any {
            val found = phrases.at(text, it)?.takeIf { _ -> unless?.at(text, it) == null }
            found != null && text.words[it].sentence == text.words[thing].sentence && isToCome(thing, found)
        }

    private fun isToCome(
        thing: Int,
        threat: Match,
    ): Boolean =
        !isDenied(text, threat) &&
            !restored &&
            text.words[threat.first].sentence !in past &&
            !isAskedFor(text, threat) &&
            firstLost >= threat.first &&
            saysWhen(thing, threat)

    private fun saysWhen(
        thing: Int,
        threat: Match,
    ): Boolean {
        val word = text.words[threat.first].text
        if (word !in ENGLISH || threat.first == thing + 1) return true
        val between = thing + 1 until threat.first

        fun holds(phrases: Phrases) = between.any { at -> phrases.at(text, at)?.let { it.last < threat.first } == true }
        return holds(NOW) ||
            (word in EXPIRY && holds(NOW_FOR_EXPIRY)) ||
            text.words[threat.first].sentence in today
    }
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

/** Whether `not` or the like is said of the threat word itself. */
internal fun isDenied(
    text: MessageText,
    threat: Match,
): Boolean {
    var at = threat.first - 1
    while (true) {
        val step =
            when {
                GOING_TO_BE.indices.all { wordIn(text, at - it, threat.first) == GOING_TO_BE[it] } -> GOING_TO_BE.size
                wordIn(text, at, threat.first) in MAY_STAND_BETWEEN -> 1
                else -> break
            }
        at -= step
    }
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
    return said(STOPPED) || said(CLOSED) ||
        (said(EXPIRED) && text.words.any { it.text == "kyc" })
}
