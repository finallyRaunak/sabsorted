// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

/** A run of words, [first] and [last] both included. */
internal class Match(
    val first: Int,
    val last: Int,
)

/** How many words lie between two matches; 0 when they touch or overlap. */
internal fun wordsBetween(
    a: Match,
    b: Match,
): Int = maxOf(b.first - a.last - 1, a.first - b.last - 1, 0)

/**
 * A word list, ready to be found in a text. An entry is one or more words, written with the
 * forms of RULE-62, `%` for any percentage and `₹` for any amount. It is written by us, never
 * taken from a message.
 */
internal class Phrases(
    vararg entries: String,
) {
    private sealed interface Position {
        fun accepts(word: Word): Boolean
    }

    private class OneOf(
        val words: Set<String>,
    ) : Position {
        override fun accepts(word: Word) = word.text in words
    }

    private object AnyPercent : Position {
        override fun accepts(word: Word) = word.text.endsWith('%')
    }

    private object AnyAmount : Position {
        override fun accepts(word: Word) = word.amount != null
    }

    private val byFirstWord = HashMap<String, MutableList<List<Position>>>()
    private val byPercent = ArrayList<List<Position>>()
    private val byAmount = ArrayList<List<Position>>()

    init {
        for (entry in entries) add(compile(entry))
    }

    private fun compile(entry: String): List<Position> {
        val parts = entry.split(' ', '-').filter { it.isNotEmpty() }
        require(parts.isNotEmpty()) { "Empty entry" }
        return parts.flatMap { part ->
            when (part) {
                "%" -> listOf(AnyPercent)
                "₹" -> listOf(AnyAmount)
                else -> positions(TextFolding.lower(TextFolding.fold(part)))
            }
        }
    }

    private fun positions(part: String): List<Position> {
        val literal = part.none { it in "{}~" }
        val whole = WordSplitter.split(part).singleOrNull()?.let { it.start == 0 && it.end == part.length } == true
        require(!literal || whole) { "Not one word: $part" }
        return VerbForms.positions(part).map(::OneOf)
    }

    private fun add(pattern: List<Position>) {
        when (val first = pattern.first()) {
            is OneOf -> for (word in first.words) byFirstWord.getOrPut(word) { ArrayList() }.add(pattern)
            AnyPercent -> byPercent.add(pattern)
            AnyAmount -> byAmount.add(pattern)
        }
    }

    /** The longest match at every word where one starts, so matches may overlap. */
    fun all(text: MessageText): List<Match> = text.words.indices.mapNotNull { at(text, it) }

    fun first(text: MessageText): Match? = text.words.indices.firstNotNullOfOrNull { at(text, it) }

    fun isIn(text: MessageText): Boolean = first(text) != null

    /** The longest entry that starts at [index]. An entry never crosses a sentence end. */
    fun at(
        text: MessageText,
        index: Int,
    ): Match? {
        val word = text.words.getOrNull(index) ?: return null
        var length = longest(text, index, byFirstWord[word.text].orEmpty(), 0)
        if (AnyPercent.accepts(word)) length = longest(text, index, byPercent, length)
        if (AnyAmount.accepts(word)) length = longest(text, index, byAmount, length)
        return if (length == 0) null else Match(index, index + length - 1)
    }

    private fun longest(
        text: MessageText,
        index: Int,
        patterns: List<List<Position>>,
        soFar: Int,
    ): Int {
        var best = soFar
        for (pattern in patterns) {
            if (pattern.size > best && matches(text, index, pattern)) best = pattern.size
        }
        return best
    }

    private fun matches(
        text: MessageText,
        index: Int,
        pattern: List<Position>,
    ): Boolean {
        if (index + pattern.size > text.words.size) return false
        val sentence = text.words[index].sentence
        return pattern.indices.all { offset ->
            val word = text.words[index + offset]
            word.sentence == sentence && pattern[offset].accepts(word)
        }
    }
}
