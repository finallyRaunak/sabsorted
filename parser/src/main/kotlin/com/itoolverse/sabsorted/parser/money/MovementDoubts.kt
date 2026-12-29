// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// The bullets of RULE-27 under which a movement word does not count.

private const val BEFORE_REACH = 4

private val NOT_YET =
    Phrases(
        "will be",
        "to be",
        "would be",
        "can be",
        "shall be",
        "may be",
        "should be",
        "get",
        "up to",
        "upto",
        "win",
        "earn",
        "if",
    )
private val FUTURE_OR_REQUEST = Phrases("{hoga}", "{jayega}", "{karein}")
private val DOING = setOf("हो", "ho", "कर", "kar", "किया", "kiya")
private val ON_CONDITION = Phrases("करने पर", "karne par", "hone par", "होने पर")
private val DENIALS = setOf("not", "नहीं", "nahi", "nahin", "never")
private const val DENIAL_REACH = 3

// `जमा कर दीजिए` asks for money as much as `जमा करें` does.
private val MAKE = setOf("कर", "kar")
private val PLEASE = Phrases("{dein}")
private val FAILURES =
    Phrases(
        "failed",
        "declined",
        "requested",
        "unsuccessful",
        "not successful",
        "could not be processed",
        "not processed",
        "विफल",
        "असफल",
        "फेल",
        "fail ho",
        "fail {hua}",
    )
private val TALKERS =
    Phrases("i", "i've", "hum", "हम", "maine", "मैंने", "mene", "मैने", "mai ne", "main ne")
private val WE = Phrases("we")
private val BANK_VOICE = Phrases("dear customer", "प्रिय ग्राहक", "debited")
private val THINGS_RECEIVED = setOf("request", "application", "order", "complaint", "query", "documents")

/** Reads the message once, then answers for each movement word. */
internal class MovementDoubts(
    private val text: MessageText,
    sender: SenderKind,
) {
    private val person = sender == SenderKind.PHONE_NUMBER
    private val notYet = NOT_YET.all(text).map { it.last }.toSet()
    private val failed = failedSentences()

    // Sentences that start with `Sent`.
    private val sentFirst =
        text.words.indices
            .filter { it == 0 || sentence(it - 1) != sentence(it) }
            .filter { text.words[it].text == "sent" }
            .map(::sentence)
            .toSet()

    // Sentences in which a person is talking or asking.
    private val talk = if (person) talkSentences() else emptySet()

    fun stops(match: Match): Boolean =
        isHopedFor(match) ||
            isStillToCome(match) ||
            isDenied(match) ||
            ON_CONDITION.at(text, match.last + 1) != null ||
            sentence(match.first) in failed ||
            isTalk(match) ||
            isReceiptOfRequest(match)

    private fun sentence(index: Int) = text.words[index].sentence

    private fun isHopedFor(match: Match): Boolean =
        (match.first - BEFORE_REACH - 1 until match.first).any {
            it in notYet && sentence(it) == sentence(match.first)
        }

    private fun isStillToCome(match: Match): Boolean {
        var next = match.last + 1
        val helper = text.words.getOrNull(next)?.text
        if (helper in DOING) next++
        val request = if (helper in MAKE) PLEASE.at(text, next) else null
        val found = FUTURE_OR_REQUEST.at(text, next) ?: request ?: return false
        return sentence(found.first) == sentence(match.last)
    }

    // `as requested` is no failure, and neither is one that only may happen: `if failed`.
    private fun failedSentences(): Set<Int> {
        val firstIf = HashMap<Int, Int>()
        text.words.forEachIndexed { index, word -> if (word.text == "if") firstIf.putIfAbsent(word.sentence, index) }
        return FAILURES
            .all(text)
            .filterNot { text.words[it.first].text == "requested" && text.words.getOrNull(it.first - 1)?.text == "as" }
            .filterNot { (firstIf[sentence(it.first)] ?: it.first) < it.first }
            .map { sentence(it.first) }
            .toSet()
    }

    // Within 3 words before, or directly after with nothing but a space between: `debited, not you?` counts.
    private fun isDenied(match: Match): Boolean {
        val before =
            (match.first - DENIAL_REACH - 1 until match.first).any {
                isDenial(it) && sentence(it) == sentence(match.first)
            }
        val next = match.last + 1
        return before || (isDenial(next) && text.between(match.last, next).isBlank())
    }

    private fun isDenial(index: Int): Boolean {
        val word = text.words.getOrNull(index)?.text ?: return false
        return word in DENIALS || word.endsWith("n't")
    }

    private fun talkSentences(): Set<Int> {
        val talking = TALKERS.all(text) + if (BANK_VOICE.isIn(text)) emptyList() else WE.all(text)
        return talking.map { sentence(it.first) }.toSet() + text.questions()
    }

    private fun isTalk(match: Match): Boolean {
        val own = sentence(match.first)
        return person && (own in talk || own in sentFirst)
    }

    private fun isReceiptOfRequest(match: Match): Boolean =
        text.words[match.first].text == "received" &&
            text.words.getOrNull(match.last + 1)?.text == "your" &&
            text.words.getOrNull(match.last + 2)?.text in THINGS_RECEIVED
}

/** The sentences that end in a question mark. */
private fun MessageText.questions(): Set<Int> =
    words.indices
        .filter { index ->
            val next = words.getOrNull(index + 1)
            val end = next?.start ?: cased.length
            next?.sentence != words[index].sentence && '?' in cased.substring(words[index].end, end)
        }.map { words[it].sentence }
        .toSet()
