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

// The spellings of each month in each language. They are prepared like text, so that nukta and the like
// never matter.
private val SPELLINGS: List<Pair<Int, List<String>>> by lazy {
    listOf(ENGLISH, HINDI).flatMap { language ->
        language.mapIndexed { index, names -> index + 1 to preparedWords(names).distinct() }
    }
}

/** A month and its spellings in the language of the word asked about. */
internal class NamedMonth(
    val month: Int,
    val spellings: List<String>,
)

/** The month that [word], a prepared word, names in full or in short, else null. */
internal fun monthNamed(word: String): NamedMonth? =
    SPELLINGS.firstOrNull { word in it.second }?.let { NamedMonth(it.first, it.second) }

internal fun englishMonth(month: Int): String = ENGLISH[month - 1].substringBefore(' ')

internal fun hindiMonth(month: Int): String = HINDI[month - 1].substringBefore(' ')
