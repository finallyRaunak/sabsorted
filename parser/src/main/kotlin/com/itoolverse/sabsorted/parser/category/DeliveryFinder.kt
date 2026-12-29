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

internal fun findDelivery(
    text: MessageText,
    sender: SenderKind,
): Delivery? {
    val person = sender == SenderKind.PHONE_NUMBER
    val seller = !person || showsSeller(text)
    val gas = if (seller) GAS.all(text) else emptyList()
    val named = (PARCEL_WORDS.all(text) + gas).sortedBy { it.first }
    val parcels = if (person) named.filterNot { isNoOrder(text, it) } else null
    val arrived = told(text, arrivals(text), parcels)
    val atTheDoor = if (seller) AT_THE_DOOR.all(text) + DISPATCHED.all(text) else emptyList()
    val groups = if (seller) MOVING + AGENT else MOVING
    val words = arrived ?: told(text, singleWordings(text, atTheDoor), parcels) ?: moving(text, person, groups)
    return words?.let { Delivery(it, delivered = arrived != null) }
}

// The wordings that need no moving word, in text order.
private fun singleWordings(
    text: MessageText,
    atTheDoor: List<Match>,
): List<Match> {
    val attempts = ATTEMPTS.all(text)
    // `could not be delivered` holds `delivered`: it counts as the attempt or not at all.
    val inAttempt = attempts.flatMap { it.first..it.last }.toSet()
    val withParcel = SOLID_PARCELS.all(text).map { text.words[it.first].sentence }.toSet()
    val elsewhere = NOT_PARCELS.all(text).map { text.words[it.first].sentence }.toSet() - withParcel
    val counted = attempts.filterNot { text.words[it.first].sentence in elsewhere }
    val alone = SENT_OR_DELIVERED.all(text).filterNot { it.first in inAttempt }
    return (alone + atTheDoor + counted).sortedBy { it.first }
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
    groups: List<Moving>,
): Match? =
    groups.firstNotNullOfOrNull { group ->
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
    val conditional = DELIVERY_CONDITIONS.all(text).map { text.words[it.first].sentence }.toSet()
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
