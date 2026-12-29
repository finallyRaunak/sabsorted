// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding
import com.itoolverse.sabsorted.parser.text.Word

// Each sentence written out in one plain form, so that a whole wording can be asked for. An amount reads
// `₹`, a masked number `acc`, any other run of 4 to 8 digits `n`, and `,` and `:` stand on their own.

private val MASKED = Regex("(x+|[*]+)[0-9]+")
private val DIGITS = Regex("[0-9]{4,8}")
private const val MARKS = ",:"

/** A pattern for a shape, folded as message text is. */
internal fun shape(pattern: String): Regex = Regex(TextFolding.fold(pattern))

/** The shape of each sentence, in order. */
internal fun MessageText.shapes(): Map<Int, String> =
    words.indices
        .groupBy { words[it].sentence }
        .mapValues { (_, own) ->
            own.joinToString(" ") { at ->
                val gap = if (at == own.first()) "" else between(at - 1, at)
                gap.filter { it in MARKS }.map { "$it " }.joinToString("") + token(words[at])
            }
        }

private fun token(word: Word): String =
    when {
        word.amount != null -> "₹"
        MASKED.matches(word.text) -> "acc"
        DIGITS.matches(word.text) -> "n"
        else -> word.text
    }
