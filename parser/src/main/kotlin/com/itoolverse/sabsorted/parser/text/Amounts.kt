// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

private val MOVED = setOf("debited", "credited")
private val BY_WITH = setOf("by", "with")

internal class Amount(
    val paise: Long,
)

/** Joins a number with its currency marker, scale word and `/-` into one word (RULE-8). */
internal class AmountJoiner private constructor(
    private val text: String,
    private val spans: List<Span>,
) {
    private val out = ArrayList<Span>(spans.size)
    private var next = 0

    private fun run(): List<Span> {
        while (next < spans.size) {
            val index = next++
            if (!readAmount(index)) out.add(spans[index])
        }
        return out
    }

    private fun word(index: Int): String = spans.getOrNull(index)?.let { text.substring(it.start, it.end) }.orEmpty()

    private fun readAmount(index: Int): Boolean {
        val number = NumberToken.of(word(index))
        val found = number?.let { amountAt(index, it) }
        if (number == null || found == null) return false
        while (out.isNotEmpty() && out.last().start >= found.span.start) out.removeAt(out.lastIndex)
        out.add(found.span)
        next = found.next
        // `Cr` or `Dr` glued to an amount is a word of its own, never a scale.
        if (number.tail in DIRECTIONS) out.add(Span(spans[index].start + number.end, spans[index].end))
        return true
    }

    private class Found(
        val span: Span,
        val next: Int,
    )

    // The amount that the number at [index] is part of, or null when it is not money.
    private fun amountAt(
        index: Int,
        number: NumberToken,
    ): Found? {
        val span = spans[index]
        val numberStart = span.start + number.start
        val numberEnd = span.start + number.end
        // A marker that the amount before has taken is not taken again.
        val taken = out.lastOrNull()?.takeIf { it.amount != null }?.end ?: 0
        val markerStart = if (number.start > 0) span.start else markerBefore(index)?.takeIf { it >= taken }
        val tail = readTail(index, number.tail, numberEnd)
        val isMoney = markerStart != null || tail.marked || followsMovement(index, numberEnd)
        val paise = if (isMoney) NumberToken.paise(text.substring(numberStart, numberEnd), tail.scale) else null
        return paise?.let { Found(Span(markerStart ?: span.start, tail.end, Amount(it)), tail.next) }
    }

    // Where the marker starts that stands before the number, or null.
    private fun markerBefore(index: Int): Int? {
        var at = spans[index].start - 1
        while (at >= 0 && text[at] in " .:") at--
        val symbol = at >= 0 && text[at] == '₹'
        return if (symbol) at else markerWordBefore(index)
    }

    private fun markerWordBefore(index: Int): Int? {
        val marker = word(index - 1)
        if (marker !in MARKERS) return null
        val from = spans[index - 1].end
        val start = spans[index].start
        val shortForm = marker == "rs" || marker == "रु"
        // A point followed by a space ends the sentence, unless the marker is a short form.
        val endsSentence = !shortForm && text.substring(from, start).contains(". ")
        val joined = !endsSentence && text.onlyBetween(from, start, if (shortForm || marker == "inr") ".:" else ":")
        return if (joined) spans[index - 1].start else null
    }

    private class Tail(
        val end: Int,
        val next: Int,
        val scale: Long,
        val marked: Boolean,
    )

    // What follows the number: a scale word, then a marker or `/-`.
    private fun readTail(
        index: Int,
        glued: String,
        numberEnd: Int,
    ): Tail {
        val direction = glued in DIRECTIONS
        var end = if (direction) numberEnd else spans[index].end
        var following = index + 1
        var scale = SCALES[glued]
        if (glued.isEmpty() && scaleFollows(index)) {
            scale = SCALES[word(following)]
            end = spans[following].end
            following++
        }
        var marked = glued in MARKERS
        val suffix = if (marked || direction) null else suffixAfter(end, following)
        if (suffix != null) {
            marked = true
            end = suffix
            if (spans.getOrNull(following)?.let { it.end <= suffix } == true) following++
        }
        return Tail(end, following, scale ?: 1L, marked)
    }

    private fun scaleFollows(index: Int): Boolean =
        word(index + 1) in SCALES && text.onlyBetween(spans[index].end, spans[index + 1].start)

    // The end of a marker or `/-` that follows offset [from], or null.
    private fun suffixAfter(
        from: Int,
        following: Int,
    ): Int? {
        var at = from
        while (at < text.length && text[at] == ' ') at++
        val span = spans.getOrNull(following)
        val marker = span?.takeIf { it.start == at && word(following) in MARKERS }
        return when {
            text.startsWith("/-", at) -> at + 2
            text.getOrNull(at) == '₹' -> (at + 1).takeUnless { numberFollows(text, it) }
            word(following) in SPELLED_MARKERS -> marker?.end
            else -> marker?.end?.takeUnless { numberFollows(text, it) }
        }
    }

    // `debited by 500` and the like need no marker, but a date must not be read as money.
    private fun followsMovement(
        index: Int,
        numberEnd: Int,
    ): Boolean {
        val dated =
            text.getOrNull(numberEnd).let { it == '-' || it == '/' } &&
                text.getOrNull(numberEnd + 1)?.isDigit() == true
        if (dated || index < 2) return false
        return word(index - 1) in BY_WITH &&
            word(index - 2) in MOVED &&
            text.onlyBetween(spans[index - 2].end, spans[index - 1].start) &&
            text.onlyBetween(spans[index - 1].end, spans[index].start, ":")
    }

    companion object {
        /** [text] is the folded lower-case copy; [spans] are its words. */
        fun join(
            text: String,
            spans: List<Span>,
        ): List<Span> = AmountJoiner(text, spans).run()
    }
}

// A marker followed by a number belongs to that number.
private fun numberFollows(
    text: String,
    from: Int,
): Boolean {
    var at = from
    while (at < text.length && text[at] in " .:") at++
    return text.getOrNull(at)?.isDigit() == true
}

/** True when only spaces, or the characters of [allowed], lie between the two offsets. */
private fun String.onlyBetween(
    from: Int,
    to: Int,
    allowed: String = "",
): Boolean = (from until to).all { this[it] == ' ' || this[it] in allowed }
