// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

// The code words written with a point after each letter, such as `O.T.P.` and `ओ. टी. पी.` (RULE-6).
private val SPELT =
    listOf(
        listOf("o", "t", "p") to "otp",
        listOf("ओ", "टी", "पी") to "ओटीपी",
        listOf("p", "i", "n") to "pin",
        listOf("d", "a", "c") to "dac",
    ).associateBy { it.first.first() }

// A point, or the Hindi sign for a short form.
private const val POINTS = ".॰"

/** Makes one word of such a short form, so that every finder reads it and its points end no sentence. */
internal object ShortForms {
    fun join(
        lower: String,
        spans: List<Span>,
    ): List<Span> {
        val out = ArrayList<Span>(spans.size)
        var at = 0
        while (at < spans.size) {
            val found =
                SPELT[lower.substring(spans[at].start, spans[at].end)]?.takeIf { spells(lower, spans, at, it.first) }
            val last = at + (found?.first?.lastIndex ?: 0)
            out.add(found?.let { Span(spans[at].start, spans[last].end, word = it.second) } ?: spans[at])
            at = last + 1
        }
        return out
    }

    private fun spells(
        lower: String,
        spans: List<Span>,
        at: Int,
        letters: List<String>,
    ): Boolean =
        letters.indices.all { index ->
            val span = spans.getOrNull(at + index) ?: return false
            val letter = lower.substring(span.start, span.end) == letters[index]
            letter && (index == 0 || pointed(lower, spans[at + index - 1].end, span.start))
        }

    // Only a point, and a space, part two letters.
    private fun pointed(
        lower: String,
        from: Int,
        to: Int,
    ): Boolean = lower[from] in POINTS && (to == from + 1 || (to == from + 2 && lower[from + 1] == ' '))
}
