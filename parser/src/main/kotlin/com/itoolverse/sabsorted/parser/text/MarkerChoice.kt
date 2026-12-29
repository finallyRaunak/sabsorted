// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

/** Which of the two numbers beside a marker it belongs to. */
private enum class Owner { BEFORE, AFTER, NEITHER }

/**
 * Says which number a marker takes when a plain number stands on both sides of it, as in
 * `500 rs 2 din` or `order 4821 rupees 500`. The number glued to the marker takes it. Otherwise
 * each side is asked whether it can be the money. The number not taken stays a word of its own.
 */
internal class MarkerChoice(
    private val text: String,
    private val spans: List<Span>,
) {
    private val words = NumberWords(text, spans)
    private val sides = MoneySides(text, spans, words)
    private val refused = HashSet<Int>()

    /** Whether the marker that starts at [markerStart] was found to belong to no number. */
    fun isRefused(markerStart: Int): Boolean = markerStart in refused

    /** Whether [marker], after the number at [index] that ends at [numberEnd], belongs to that number. */
    fun takenByNumberBefore(
        index: Int,
        numberEnd: Int,
        marker: Span,
    ): Boolean {
        val owner = owner(index, numberEnd, marker)
        if (owner == Owner.NEITHER) refused.add(marker.start)
        return owner == Owner.BEFORE
    }

    private fun owner(
        index: Int,
        numberEnd: Int,
        marker: Span,
    ): Owner {
        val name = text.substring(marker.start, marker.end)
        val after = numberAfter(index, marker, name)
        return when {
            after == null || marker.start == numberEnd -> Owner.BEFORE
            text.substring(marker.end, spans[after].start).let { it == "" || it == "." } -> Owner.AFTER
            else -> choose(index, after, name in SPELLED_MARKERS)
        }
    }

    private fun choose(
        before: Int,
        after: Int,
        spelled: Boolean,
    ): Owner {
        val beforeCan = sides.canBeBefore(before)
        val afterCan = sides.canBeAfter(after, beforeCan)
        val beforeLooks = looksLikeMoney(before)
        val oneLooks = beforeCan && beforeLooks != looksLikeMoney(after)
        return when {
            beforeCan != afterCan -> if (beforeCan) Owner.BEFORE else Owner.AFTER
            oneLooks -> if (beforeLooks) Owner.BEFORE else Owner.AFTER
            !spelled -> Owner.AFTER
            beforeCan -> Owner.BEFORE
            else -> Owner.NEITHER
        }
    }

    // A comma group or decimals.
    private fun looksLikeMoney(index: Int): Boolean = words.written(index).any { it == ',' || it == '.' }

    // The word of the number that the marker could take after it.
    private fun numberAfter(
        index: Int,
        marker: Span,
        name: String,
    ): Int? {
        var at = marker.end
        while (at < text.length && text[at] in " .:") at++
        val joins = name == "₹" || markerJoins(text, name, marker.end, at)
        val next = (index + 1..index + 2).firstOrNull { spans.getOrNull(it)?.start == at }
        return next?.takeIf { joins && NumberToken.of(words.word(it))?.start == 0 }
    }
}

/** Whether the marker that ends at [from] and the number that starts at [to] belong together. */
internal fun markerJoins(
    text: String,
    marker: String,
    from: Int,
    to: Int,
): Boolean {
    val shortForm = marker == "rs" || marker == "रु" || marker == "रू"
    // A point followed by a space ends the sentence, unless the marker is a short form.
    val endsSentence = !shortForm && text.substring(from, to).contains(". ")
    val allowed = if (shortForm || marker == "inr") " .:" else " :"
    return !endsSentence && (from until to).all { text[it] in allowed }
}

/** Whether a `-`, `/` or `:` and more digits follow, as in a date or a time. */
internal fun joinedToDigits(
    text: String,
    end: Int,
): Boolean {
    val mark = text.getOrNull(end)
    return (mark == '-' || mark == '/' || mark == ':') && text.getOrNull(end + 1)?.isDigit() == true
}
