// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename") // Named for the finding, not its result.

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

/** [delivered] only when the message says the parcel has arrived. */
internal class Delivery(
    val words: Match,
    val delivered: Boolean,
)

private const val NEGATION_REACH = 4

private const val FOLLOWING_REACH = 2
private const val CLOSE = 2

// RULE-31.
private val OUT_FOR_DELIVERY = Phrases("out for delivery")

// A person may deliver a speech or a baby: in their message these need a parcel beside them.
private val PARCEL_WORDS = Phrases("parcel", "package", "shipment", "courier", "order", "पार्सल", "ऑर्डर")
private val ENOUGH_ALONE =
    Phrases(
        "out for delivery",
        "delivered",
        "shipped",
        "dispatched",
        "handed to",
        "डिलीवरी के लिए",
        "डिलीवर",
        "delivery ke liye",
        "deliver ho",
        "deliver {hua}",
        "deliver {hoga}",
        "deliver kar diya",
        "deliver kar di",
        "deliver kar diye",
        "delivery kar diya",
        "delivery kar di",
        "delivery kar diye",
    )

// Tried and not done: news of a parcel all the same, unless it is something sent to a phone or inbox.
private val ATTEMPTS =
    Phrases(
        "tried to deliver",
        "attempted to deliver",
        "delivery attempt",
        "unable to deliver",
        "could not deliver",
        "could not be delivered",
        "undelivered",
    )
private val NOT_PARCELS = Phrases("email", "e-mail", "sms", "message", "statement", "e-statement", "mail", "alert")

/** Words that make a delivery only when said of one of [things]. */
private class Moving(
    val things: Phrases,
    val states: Phrases,
)

private val MOVING =
    listOf(
        Moving(
            Phrases("parcel", "package", "shipment", "courier", "order"),
            Phrases("arriving", "arrive", "on the way", "at your door", "at your gate", "reached"),
        ),
        Moving(
            Phrases("पार्सल", "ऑर्डर"),
            Phrases(
                "भेज दिया",
                "भेज दी",
                "भेज दिए",
                "भेज{past} {gaya}",
                "पहुंच~",
                "रास्ते में",
                "आएगा",
                "आएगी",
                "आएंगे",
                "आ रहा",
                "आ रही",
                "आ रहे",
            ),
        ),
        Moving(
            Phrases("parcel", "order"),
            Phrases(
                "bhej diya",
                "bhej di",
                "bhej{past} {gaya}",
                "pahunch~",
                "raaste me",
                "raaste mein",
                "raste me",
                "raste mein",
                "aa raha",
                "aa rahi",
                "aa rahe",
                "aayega",
                "aayegi",
                "aayenge",
            ),
        ),
    )

private val HAS_ARRIVED =
    Phrases(
        "delivered",
        "डिलीवर कर दिया",
        "डिलीवर कर दी",
        "डिलीवर कर दिए",
        "डिलीवर हो {gaya}",
        "डिलीवर किया {gaya}",
        "डिलीवर {hua}",
        "deliver ho {gaya}",
        "deliver {hua}",
        "deliver kar diya",
        "deliver kar di",
        "deliver kar diye",
        "delivery kar diya",
        "delivery kar di",
        "delivery kar diye",
    )
private val NOT_HAPPENED =
    Phrases(
        "will",
        "to be",
        "would be",
        "shall be",
        "not",
        "wasn't",
        "isn't",
        "hasn't",
        "couldn't",
        "undelivered",
        "नहीं",
        "nahi",
        "nahin",
        "being",
        "can be",
        "may be",
        "never",
        "once",
        "when",
        "until",
        "till",
        "after",
        "get",
        "to have been",
    )

// Said just after: still to come or denied.
private val TAKEN_BACK = Phrases("{jayega}", "नहीं", "nahi", "nahin")

// These deny or ask only where they end the sentence: `delivered to no. 12` denies nothing.
private val ENDING_WORDS = Phrases("no", "kya", "क्या")
private val CONDITIONS = Phrases("if", "अगर", "यदि", "agar")

internal fun findDelivery(
    text: MessageText,
    sender: SenderKind,
): Delivery? {
    val person = sender == SenderKind.PHONE_NUMBER
    val parcels = if (person) PARCEL_WORDS.all(text).filterNot { isNoOrder(text, it) } else null
    val arrived = told(text, arrivals(text), parcels)
    val words = arrived ?: told(text, singleWordings(text), parcels) ?: moving(text, person)
    return words?.let { Delivery(it, delivered = arrived != null) }
}

// The wordings that need no moving word, in text order.
private fun singleWordings(text: MessageText): List<Match> {
    val attempts = ATTEMPTS.all(text)
    // `could not be delivered` holds `delivered`: it counts as the attempt or not at all.
    val inAttempt = attempts.flatMap { it.first..it.last }.toSet()
    val elsewhere = NOT_PARCELS.all(text).map { text.words[it.first].sentence }.toSet()
    val counted = attempts.filterNot { text.words[it.first].sentence in elsewhere }
    return (ENOUGH_ALONE.all(text).filterNot { it.first in inAttempt } + counted).sortedBy { it.first }
}

// [parcels] is null for a business, whose wording needs nothing beside it.
private fun told(
    text: MessageText,
    found: List<Match>,
    parcels: List<Match>?,
): Match? {
    if (parcels == null) return found.firstOrNull()
    return found.firstOrNull { OUT_FOR_DELIVERY.at(text, it.first) != null }
        ?: nearestPair(parcels, found) { sameSentence(text, it) }?.let { quoted(text, it) }
}

private fun moving(
    text: MessageText,
    person: Boolean,
): Match? =
    MOVING.firstNotNullOfOrNull { group ->
        val things = group.things.all(text).filterNot { isNoOrder(text, it) }
        val pair =
            nearestPair(things, group.states.all(text)) {
                !person || (it.apart <= CLOSE && sameSentence(text, it))
            }
        pair?.let { quoted(text, it) }
    }

// The wordings of arrival that are not denied, asked, still to come or conditional.
private fun arrivals(text: MessageText): List<Match> {
    val found = HAS_ARRIVED.all(text)
    if (found.isEmpty()) return found
    val conditional = CONDITIONS.all(text).map { text.words[it.first].sentence }.toSet()
    val denials = NOT_HAPPENED.all(text).map { it.last }.toSet()
    val takenBack = TAKEN_BACK.all(text).map { it.first }.toSet() + endingWords(text)
    val asked = askedSentences(text)
    val lastComma = lastCommas(text)
    return found.filterNot { match ->
        val sentence = text.words[match.first].sentence

        fun sameAs(at: Int) = text.words.getOrNull(at)?.sentence == sentence
        val before = match.first - NEGATION_REACH - 1 until match.first
        val after = match.last + 1..match.last + FOLLOWING_REACH
        // After a comma the question is another one: `delivered, how was it?`.
        val questioned = sentence in asked && (lastComma[sentence] ?: -1) < match.last
        sentence in conditional ||
            questioned ||
            before.any { it in denials && sameAs(it) } ||
            after.any { it in takenBack && sameAs(it) }
    }
}

// The places of [ENDING_WORDS] that end their sentence or follow a colon.
private fun endingWords(text: MessageText): List<Int> =
    ENDING_WORDS
        .all(text)
        .map { it.first }
        .filter {
            val last = text.words.getOrNull(it + 1)?.sentence != text.words[it].sentence
            last || (it > 0 && ':' in text.between(it - 1, it))
        }

// For each sentence with a comma, the word that its last comma follows.
private fun lastCommas(text: MessageText): Map<Int, Int> =
    (0 until text.words.size - 1)
        .filter { ',' in text.between(it, it + 1) }
        .associateBy { text.words[it].sentence }

private fun askedSentences(text: MessageText): Set<Int> =
    text.words.indices
        .filter { index ->
            val next = text.words.getOrNull(index + 1)
            val end = next?.start ?: text.cased.length
            next?.sentence != text.words[index].sentence && '?' in text.cased.substring(text.words[index].end, end)
        }.map { text.words[it].sentence }
        .toSet()
