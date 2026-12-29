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
    private val choice = MarkerChoice(text, spans)
    private val bank = BankAmounts(text, spans)
    private var next = 0
    private val asksForCode by lazy { spans.indices.any { word(it) in CODE_NOUNS } }

    private fun run(): List<Span> {
        while (next < spans.size) {
            val index = next++
            if (!readAmount(index)) out.add(spans[index])
        }
        return out
    }

    private fun word(index: Int): String =
        spans.getOrNull(index)?.let { it.word ?: text.substring(it.start, it.end) }.orEmpty()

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
        val markerStart =
            if (number.start >
                0
            ) {
                span.start
            } else {
                markerBefore(index)?.takeIf { it >= taken && !choice.isRefused(it) }
            }
        val tail = readTail(index, number.tail, numberEnd)
        val written = text.substring(numberStart, numberEnd)
        val marked =
            markerStart != null || tail.marked || followsMovement(index, written) || bank.follows(index, written)
        val doubtful = startsWithPoint(text, numberStart) || mayBeCrore(text, tail.end, written, tail.scale)
        val isMoney = marked && !doubtful && !keepsCode(written, markerStart, Span(numberStart, numberEnd), tail.end)
        val paise = if (isMoney) NumberToken.paise(written, tail.scale) else null
        return paise?.let { Found(Span(markerStart ?: span.start, tail.end, Amount(it)), tail.next) }
    }

    // A longer spelling of rupees beside what may be the message's code leaves it a plain number.
    private fun keepsCode(
        written: String,
        markerStart: Int?,
        number: Span,
        end: Int,
    ): Boolean {
        val before = text.substring(markerStart ?: number.start, number.start)
        return mayBeCode(written, before, text.substring(number.end, end)) && asksForCode &&
            !isMovedMoney(text, markerStart ?: number.start, end)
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
        val joined = markerJoins(text, marker, spans[index - 1].end, spans[index].start)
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
        if (glued.isEmpty() && text.scaleFollows(spans, index, word(index + 1))) {
            scale = SCALES[word(following)]
            end = spans[following].end
            following++
        }
        var marked = glued in MARKERS
        val suffix = if (marked || direction) null else suffixAfter(index, end, following)
        if (suffix != null) {
            marked = true
            end = suffix
            if (spans.getOrNull(following)?.let { it.end <= suffix } == true) following++
        }
        return Tail(end, following, scale ?: 1L, marked)
    }

    // The end of a `/-`, or of a marker that belongs to this number, that follows offset [from].
    private fun suffixAfter(
        index: Int,
        from: Int,
        following: Int,
    ): Int? {
        var at = from
        while (at < text.length && text[at] == ' ') at++
        val span = spans.getOrNull(following)
        val marker =
            when {
                text.getOrNull(at) == '₹' -> {
                    Span(at, at + 1)
                }

                else -> {
                    span?.takeIf {
                        it.start == at &&
                            (
                                word(following) in MARKERS ||
                                    isRupay(text, spans, following)
                            )
                    }
                }
            }
        return when {
            text.startsWith("/-", at) -> at + 2
            else -> marker?.takeIf { choice.takenByNumberBefore(index, from, it) }?.end
        }
    }

    // `debited by 500` and the like need no marker, but a date must not be read as money.
    private fun followsMovement(
        index: Int,
        written: String,
    ): Boolean =
        index >= 2 &&
            word(index - 1) in BY_WITH &&
            word(index - 2) in MOVED &&
            text.onlyBetween(spans[index - 2].end, spans[index - 1].start) &&
            text.onlyBetween(spans[index - 1].end, spans[index].start, ":") &&
            !isDate(text, spans[index].end, word(index + 1), written)

    companion object {
        /** [text] is the folded lower-case copy; [spans] are its words. */
        fun join(
            text: String,
            spans: List<Span>,
        ): List<Span> = AmountJoiner(text, spans).run()
    }
}

/** True when only spaces, or the characters of [allowed], lie between the two offsets. */
private fun String.onlyBetween(
    from: Int,
    to: Int,
    allowed: String = "",
): Boolean = (from until to).all { this[it] == ' ' || this[it] in allowed }

private fun String.scaleFollows(
    spans: List<Span>,
    index: Int,
    next: String,
): Boolean = next in SCALES && onlyBetween(spans[index].end, spans[index + 1].start)
