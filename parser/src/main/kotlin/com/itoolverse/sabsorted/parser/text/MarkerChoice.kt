// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

/**
 * Says which number a marker takes when a plain number stands on both sides of it, as in
 * `500 rs 2 din` or `order 4821 rupees 500`. The number not taken stays a word of its own.
 */
internal class MarkerChoice(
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

    /**
     * Whether [marker], written after the number at [index] that ends at [numberEnd], belongs to that
     * number and not to one that follows the marker.
     */
    fun takenByNumberBefore(
        index: Int,
        numberEnd: Int,
        marker: Span,
    ): Boolean {
        val name = text.substring(marker.start, marker.end)
        val after = numberAfter(index, marker, name)
        // A marker written against a number is that number's.
        return when {
            after == null || marker.start == numberEnd -> true
            text.substring(marker.end, spans[after.first].start).let { it == "" || it == "." } -> false
            isCountOrPhone(after.first, after.second) -> true
            isIdentifier(index) -> false
            else -> takenOnLooks(written(index), after, name)
        }
    }

    private fun takenOnLooks(
        before: String,
        after: Pair<Int, NumberToken>,
        marker: String,
    ): Boolean {
        val beforeLooks = looksLikeMoney(before)
        return when {
            beforeLooks != looksLikeMoney(written(after.first)) -> beforeLooks
            isCode(after.first) -> true
            else -> marker in SPELLED_MARKERS
        }
    }

    private fun word(index: Int): String = spans.getOrNull(index)?.let { text.substring(it.start, it.end) }.orEmpty()

    private fun written(index: Int): String {
        val word = word(index)
        val number = NumberToken.of(word)
        return number?.let { word.substring(it.start, it.end) }.orEmpty()
    }

    private fun looksLikeMoney(number: String): Boolean = ',' in number || '.' in number

    // The number that the marker could take after it, with the index of its word.
    private fun numberAfter(
        index: Int,
        marker: Span,
        name: String,
    ): Pair<Int, NumberToken>? {
        var at = marker.end
        while (at < text.length && text[at] in " .:") at++
        val joins = name == "₹" || markerJoins(text, name, marker.end, at)
        val next = (index + 1..index + 2).firstOrNull { spans.getOrNull(it)?.start == at }
        val number = next?.takeIf { joins }?.let { NumberToken.of(word(it)) }
        return number?.takeIf { it.start == 0 }?.let { next to it }
    }

    // `order 4821`, `ref no 4821`, `XX-4821`: the number names something.
    private fun isIdentifier(index: Int): Boolean {
        val sentence = sentences[index]
        var at = index - 1
        var numbered = false
        while (at >= 0 && sentences[at] == sentence && word(at) in BETWEEN_NAME_AND_NUMBER) {
            numbered = numbered || word(at) == "no"
            at--
        }
        val name = if (at >= 0 && sentences[at] == sentence) word(at) else ""
        val masked = name.length > 1 && name.all { it == 'x' }
        val starred = text.getOrNull(spans[index].start - 1) == '*'
        return starred || masked || name in IDENTIFIERS || (numbered && name == "bill")
    }

    // A count, a time, a date or a phone number, whatever stands before the marker.
    private fun isCountOrPhone(
        index: Int,
        number: NumberToken,
    ): Boolean {
        val end = spans[index].start + number.end
        var at = end
        while (at < text.length && text[at] == ' ') at++
        val counted = number.tail.isEmpty() && (word(index + 1) in UNITS || text.getOrNull(at) == '%')
        return counted || joinedToDigits(text, end) || isPhone(word(index), end)
    }

    private fun isPhone(
        word: String,
        end: Int,
    ): Boolean {
        if (!word.all { it.isDigit() }) return false
        val helpline =
            PHONE_STARTS.any(word::startsWith) &&
                text.getOrNull(end).let { it == ' ' || it == '-' } &&
                text.getOrNull(end + 1)?.isDigit() == true
        return word.length >= PHONE_DIGITS || helpline
    }

    private fun isCode(index: Int): Boolean {
        val word = word(index)
        return word.length in CODE_DIGITS && word.all { it.isDigit() } && sentences[index] in codeSentences
    }

    private companion object {
        const val PHONE_DIGITS = 10
        val CODE_DIGITS = 4..8
        val PHONE_STARTS = listOf("1800", "1860")
        val CODE_WORDS = setOf("otp", "code", "pin", "password", "ओटीपी", "कोड", "पिन")
        val BETWEEN_NAME_AND_NUMBER = setOf("no", "number", "id", "is")
        val IDENTIFIERS =
            (
                "order booking account a/c acct card ending code otp pin ref txn txnid invoice ticket consumer " +
                    "खाता खाते ऑर्डर कोड ओटीपी"
            ).split(" ").toSet()
        val UNITS =
            (
                "din days day minute minutes min mins hour hours hrs hr ghante ghanta months month mahine weeks week " +
                    "hafte years year saal sec secs seconds items item times baje kg km gb mb kb tb points दिन दिनों " +
                    "घंटे घंटा मिनट महीने महीना हफ्ते साल सेकंड बजे"
            ).split(" ").toSet()
    }
}

/** Whether the marker that ends at [from] and the number that starts at [to] belong together. */
internal fun markerJoins(
    text: String,
    marker: String,
    from: Int,
    to: Int,
): Boolean {
    val shortForm = marker == "rs" || marker == "रु"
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
