// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

/** The working copy of one message body, cut into words and sentences (RULE-5, 6, 52, 59). */
internal class MessageText private constructor(
    val cased: String,
    val words: List<Word>,
    /** The body was longer than [READ_LIMIT]. */
    val cut: Boolean,
    /** Index of the first word that may not be offered as a code (RULE-52); `words.size` when not cut. */
    val codesUntil: Int,
    private val nuktas: List<Int>,
) {
    /** The stretch of [cased] as the message wrote it, with its nuktas, for text that is shown. */
    fun written(
        start: Int,
        end: Int,
    ): String {
        val out = StringBuilder(cased.substring(start, end))
        // [nuktas] is in order, so only those inside the stretch are read.
        var next = nuktas.binarySearch(start + 1).let { if (it < 0) -it - 1 else it }
        var added = 0
        while (next < nuktas.size && nuktas[next] <= end) {
            out.insert(nuktas[next++] - start + added++, TextFolding.NUKTA_MARK)
        }
        return out.toString()
    }

    /** The characters between two words. */
    fun between(
        left: Int,
        right: Int,
    ): String {
        val from = words[left].end
        val to = words[right].start
        return if (to > from) cased.substring(from, to) else ""
    }

    companion object {
        const val READ_LIMIT = 4_000
        private const val UNFINISHED_TAIL = 200
        private const val STOPS = ".!?।"
        private val LINKS = listOf("Is ", "Hai ")
        private val GLUED_SHORT_FORMS = listOf("rs", "रु", "रू")
        private val SHORT_FORMS =
            setOf("rs", "re", "no", "dr", "mr", "mrs", "ms", "st", "ref", "avl", "bal", "acct", "txn", "रु", "रू")

        fun of(body: String): MessageText {
            val cut = body.length > READ_LIMIT
            val end = if (cut) cutPoint(body) else body.length
            val nuktas = ArrayList<Int>()
            val cased = TextFolding.fold(body.substring(0, end), nuktas)
            val words = words(cased)
            val codesUntil = if (cut) codesUntil(cased, words, lineEndsAt(body, end)) else words.size
            return MessageText(cased, words, cut, codesUntil, nuktas)
        }

        private fun words(cased: String): List<Word> {
            val lower = TextFolding.lower(cased)
            var sentence = 0
            var previousEnd = -1
            var previous = ""
            var spelt = false
            return AmountJoiner.join(lower, ShortForms.join(lower, WordSplitter.split(lower))).map { span ->
                // The last point of `O.T.P.` ends a sentence only where a new one is seen to begin.
                val goesOn = spelt && !opensSentence(cased, span.start)
                if (previousEnd >= 0 && sentenceEnds(cased, previousEnd, span.start, previous, goesOn)) sentence++
                previousEnd = span.end
                spelt = span.word != null
                previous = span.word ?: lower.substring(span.start, span.end)
                Word(previous, cased.substring(span.start, span.end), span.start, span.end, sentence, span.amount)
            }
        }

        // Whether a sentence ends between a word ending at [from] and [to].
        fun sentenceEnds(
            cased: String,
            from: Int,
            to: Int,
            word: String,
            goesOn: Boolean = false,
        ): Boolean =
            (from until to).any { at ->
                val char = cased[at]
                val spaced = at + 1 == cased.length || cased[at + 1] == ' ' || cased[at + 1] == '\n'
                val shortForm = char == '.' && at == from && (goesOn || isShortForm(word.substringAfterLast(' ')))
                char == '\n' || (char in STOPS && spaced && !shortForm)
            }

        // A capital and then a small letter, as in `Do`. `Is` and `Hai` say what the word before them is.
        private fun opensSentence(
            cased: String,
            at: Int,
        ): Boolean {
            val titled = cased[at].isUpperCase() && cased.getOrNull(at + 1)?.isLowerCase() == true
            return titled && LINKS.none { cased.startsWith(it, at) }
        }

        // `rs` and `रु` are also written against the number: `500rs.`.
        private fun isShortForm(word: String): Boolean =
            word in SHORT_FORMS ||
                GLUED_SHORT_FORMS.any {
                    word.endsWith(it) &&
                        word.getOrNull(word.length - it.length - 1)?.isDigit() == true
                }

        /** The last space up to the limit. Without one, the unfinished word at the limit is left out. */
        private fun cutPoint(body: String): Int {
            var at = READ_LIMIT
            while (at > 0 && !TextFolding.isSpace(body[at].code)) at--
            if (at == 0) {
                at = READ_LIMIT
                if (partOfWord(body[at])) {
                    while (at > 0 && partOfWord(body[at - 1])) at--
                }
            }
            return at
        }

        private fun partOfWord(char: Char): Boolean =
            WordSplitter.isWordChar(char.code) || char.isSurrogate() || char == ',' || char == '.'

        // Whether the run of space around the cut holds a line break.
        private fun lineEndsAt(
            body: String,
            cut: Int,
        ): Boolean {
            var at = cut
            while (at > 0 && TextFolding.isSpace(body[at - 1].code)) at--
            while (at < body.length && TextFolding.isSpace(body[at].code)) {
                if (body[at] == '\n' || body[at] == '\r') return true
                at++
            }
            return false
        }

        private fun codesUntil(
            cased: String,
            words: List<Word>,
            lineEnded: Boolean,
        ): Int {
            val last = words.lastOrNull()
            val finished = last == null || lineEnded || sentenceEnds(cased, last.end, cased.length, last.text)
            val tail = cased.length - UNFINISHED_TAIL
            val first = if (finished) -1 else words.indexOfFirst { it.sentence == last?.sentence && it.end > tail }
            return if (first < 0) words.size else first
        }
    }
}
