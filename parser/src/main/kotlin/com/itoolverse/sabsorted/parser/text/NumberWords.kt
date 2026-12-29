// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

/** The words of a text before amounts are joined, as the choice between two numbers asks about them. */
internal class NumberWords(
    private val text: String,
    private val spans: List<Span>,
) {
    // The sentence of every word, and the sentences with a code word. Worked out once, and only if asked for.
    private val sentences: IntArray by lazy {
        var sentence = 0
        IntArray(spans.size) { at ->
            val before = spans.getOrNull(at - 1)
            val ends =
                before != null &&
                    MessageText.sentenceEnds(text, before.end, spans[at].start, word(at - 1))
            if (ends) sentence++
            sentence
        }
    }
    private val codeSentences: Set<Int> by lazy {
        spans.indices
            .filter { word(it) in CODE_WORDS }
            .map { sentences[it] }
            .toSet()
    }

    fun word(index: Int): String = spans.getOrNull(index)?.let { text.substring(it.start, it.end) }.orEmpty()

    /** The number inside the word, without a marker or a word glued to it. */
    fun written(index: Int): String {
        val word = word(index)
        val number = NumberToken.of(word)
        return number?.let { word.substring(it.start, it.end) }.orEmpty()
    }

    fun numberEnd(index: Int): Int = spans[index].start + (NumberToken.of(word(index))?.end ?: 0)

    /** Digits only, [length] of them. */
    fun isPlain(
        index: Int,
        length: IntRange,
    ): Boolean = word(index).let { word -> word.length in length && word.all { it.isDigit() } }

    /** A number of 4 to 8 digits in a sentence with a code word. */
    fun mayBeCode(index: Int): Boolean = isPlain(index, CODE_DIGITS) && sentences[index] in codeSentences

    /** The word before the number in its sentence, passing over the words in [skipped]. */
    fun nameBefore(
        index: Int,
        skipped: Set<String> = emptySet(),
    ): String {
        var at = index - 1
        while (at >= 0 && sentences[at] == sentences[index] && word(at) in skipped) at--
        return if (at >= 0 && sentences[at] == sentences[index]) word(at) else ""
    }

    private companion object {
        val CODE_DIGITS = 4..8
        val CODE_WORDS = setOf("otp", "code", "pin", "password", "ओटीपी", "कोड", "पिन")
    }
}
