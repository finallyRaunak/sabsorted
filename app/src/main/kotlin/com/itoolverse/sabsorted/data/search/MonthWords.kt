// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.search

private val ENGLISH =
    listOf(
        "january jan",
        "february feb",
        "march mar",
        "april apr",
        "may",
        "june jun",
        "july jul",
        "august aug",
        "september sep sept",
        "october oct",
        "november nov",
        "december dec",
    )

// The first of each is the spelling put into the index.
private val HINDI =
    listOf(
        "जनवरी जन",
        "फ़रवरी फ़र",
        "मार्च",
        "अप्रैल अप्रेल अप्रै",
        "मई",
        "जून",
        "जुलाई जुल",
        "अगस्त अग",
        "सितंबर सितम्बर सित",
        "अक्तूबर अक्टूबर अक्तू अक्टू",
        "नवंबर नवम्बर नव",
        "दिसंबर दिसम्बर दिस",
    )

// Spellings go through the same preparing as text, so that nukta and the like never matter.
private val MONTHS: Map<String, Int> by lazy {
    listOf(ENGLISH, HINDI)
        .flatMap { language ->
            language.flatMapIndexed { index, names -> searchWords(names).map { it to index + 1 } }
        }.toMap()
}

/** 1 to 12 when [word], as [searchWords] gives it, is a month or its short form, else null. */
internal fun monthNamed(word: String): Int? = MONTHS[word]

internal fun englishMonth(month: Int): String = ENGLISH[month - 1].substringBefore(' ')

internal fun hindiMonth(month: Int): String = HINDI[month - 1].substringBefore(' ')
