// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename") // Named for the finding, not its result.

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

/** [delivered] only when the message says the parcel has arrived. */
internal class Delivery(
    val words: Match,
    val delivered: Boolean,
)

private const val NEGATION_REACH = 4

// RULE-31.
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
    )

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
    )
private val CONDITIONS = Phrases("if", "अगर", "यदि", "agar")

internal fun findDelivery(text: MessageText): Delivery? {
    val arrived = arrived(text)
    val words = arrived ?: ENOUGH_ALONE.first(text) ?: moving(text)
    return words?.let { Delivery(it, delivered = arrived != null) }
}

private fun moving(text: MessageText): Match? =
    MOVING.firstNotNullOfOrNull { group ->
        val things = group.things.all(text).filterNot { isPurpose(text, it) }
        nearestPair(things, group.states.all(text))?.let { quoted(text, it) }
    }

// The first wording of arrival that is neither denied, still to come nor conditional.
private fun arrived(text: MessageText): Match? {
    val found = HAS_ARRIVED.all(text)
    if (found.isEmpty()) return null
    val conditional = CONDITIONS.all(text).map { text.words[it.first].sentence }.toSet()
    val denials = NOT_HAPPENED.all(text).map { it.last }.toSet()
    return found.firstOrNull { match ->
        val sentence = text.words[match.first].sentence
        val denied =
            (match.first - NEGATION_REACH - 1 until match.first).any {
                it in denials && text.words[it].sentence == sentence
            }
        sentence !in conditional && !denied
    }
}
