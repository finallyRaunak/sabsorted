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
private val DENIALS = setOf("not", "नहीं", "नही", "nahi", "nahin", "nhi", "never")
private const val DENIAL_REACH = 3

// `जमा कर दीजिए` asks for money as much as `जमा करें` does.
private val MAKE = setOf("कर", "kar")
private val PLEASE = Phrases("{dein}")
private val TALKERS =
    Phrases("i", "i've", "hum", "हम", "humne", "हमने", "maine", "मैंने", "mene", "मैने", "mai ne", "main ne")
private val WE = Phrases("we")
private val BANK_VOICE = Phrases("dear customer", "प्रिय ग्राहक", "debited")
private val WAITING = setOf("pending", "registered")
private val REQUESTED = setOf("of", "for")

// These say outright that money came: a request that is only `registered` or `received` does not stop them.
private val CAME = setOf("credited", "deposited", "जमा", "क्रेडिट")
private val THINGS_RECEIVED = setOf("request", "application", "order", "complaint", "query", "documents")

/** Reads the message once, then answers for each movement word. */
internal class MovementDoubts(
    private val text: MessageText,
    sender: SenderKind,
) {
    private val person = sender == SenderKind.PHONE_NUMBER
    private val notYet = NOT_YET.all(text).map { it.last }.toSet()
    private val failures = Failures(text)

    // Sentences that start with `Sent`.
    private val sentFirst =
        text.words.indices
            .filter { it == 0 || sentence(it - 1) != sentence(it) }
            .filter { text.words[it].text == "sent" }
            .map(::sentence)
            .toSet()

    // For each sentence with a `request`, where the first one stands; and the sentences still waiting.
    private val requestAt =
        text.words.indices
            .filter { text.words[it].text == "request" }
            .asReversed()
            .associateBy { sentence(it) }
    private val waiting =
        text.words
            .filter { it.text in WAITING }
            .map { it.sentence }
            .toSet()
    private val pending =
        text.words
            .filter { it.text == "pending" }
            .map { it.sentence }
            .toSet()

    // Sentences in which a person is talking or asking.
    private val talk = if (person) talkSentences() else emptySet()

    fun stops(match: Match): Boolean =
        isHopedFor(match) ||
            isStillToCome(match) ||
            isDenied(match) ||
            ON_CONDITION.at(text, match.last + 1) != null ||
            failures.stops(match) ||
            isTalk(match) ||
            isReceiptOfRequest(match) ||
            isRequestOnly(match)

    private fun sentence(index: Int) = text.words[index].sentence

    // `your request of Rs 5 is received` takes a request down; no money came.
    private fun isRequestOnly(match: Match): Boolean {
        val asked = requestAt[sentence(match.first)] ?: return false
        val word = text.words[match.first].text
        val taken = word == "received" && asked < match.first && !text.isOwnAmount(match.first - 1)
        val stopping = if (word in CAME) pending else waiting
        val held = sentence(match.first) in stopping && CREDIT_WORDS.at(text, match.first) != null
        return taken || held
    }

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

// `Rs 500 received` is money; `your request is received` and `request of Rs 500 received` are not.
private fun MessageText.isOwnAmount(index: Int): Boolean {
    val asked = words.getOrNull(index - 1)?.text in REQUESTED && words.getOrNull(index - 2)?.text == "request"
    return words[index].amount != null && !asked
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
