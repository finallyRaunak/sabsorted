// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText

// How strongly a number is linked to the code words; the lowest is the strongest.
internal const val STATED = 1
internal const val BEFORE_WORD = 2
private const val SAME_SENTENCE = 3
private const val OTHER_SENTENCE = 4
internal const val ANYWHERE = 5

private const val CODE_REACH = 8
private const val LONGEST_ARTICLE = 2
private val STATING_WORDS = LINK_WORDS + "are"

/** A candidate with what speaks for it. */
internal class Scored(
    val code: Candidate,
    val strength: Int,
    val direct: Boolean,
    /** After `is`, `:` and the like, in a sentence with a strong word before it. */
    val statedAfterIs: Boolean,
    /** The code words this number is stated by or stands before. */
    val claims: List<CodeWord>,
    /** Words to the nearest code word. */
    val distance: Int,
)

/** Says what speaks for each candidate of one message. */
internal class CodeStrength(
    private val text: MessageText,
    private val words: CodeWords,
) {
    private val forms = DirectForms(text)

    // The first strong word of each sentence that has one.
    private val strongBySentence =
        words.all
            .filter { it.strong && !it.warned }
            .asReversed()
            .associateBy { text.words[it.match.first].sentence }

    // How many colons stand before each word.
    private val colons =
        IntArray(text.words.size).also { counts ->
            for (at in 1 until counts.size) {
                counts[at] = counts[at - 1] + if (':' in text.between(at - 1, at)) 1 else 0
            }
        }

    fun score(codes: List<Candidate>): List<Scored> {
        // Where the number stands that each code word states directly.
        val used = HashMap<CodeWord, Int>()
        for (code in codes) {
            around(words.all, code).filter { follows(code, it, STATING_WORDS) }.forEach { used[it] = code.first }
        }
        return codes.map { score(it, used) }
    }

    // A code word gives its strength to one number. A later `is 4821` needs a code word of its own.
    private fun hasOwnWord(
        code: Candidate,
        used: Map<CodeWord, Int>,
    ): Boolean {
        val sentence = text.words[code.first].sentence
        var at = words.all.binarySearch { if (it.match.first < code.first) -1 else 1 }.let { -it - 2 }
        while (at >= 0 && text.words[words.all[at].match.first].sentence == sentence) {
            val word = words.all[at]
            if (!word.warned && (used[word] ?: code.first) >= code.first) return true
            at--
        }
        return false
    }

    private fun score(
        code: Candidate,
        used: Map<CodeWord, Int>,
    ): Scored {
        val sentence = text.words[code.first].sentence
        val previous =
            text.words
                .getOrNull(code.first - 1)
                ?.takeIf { it.sentence == sentence }
                ?.text
        val stated = previous in STATING_WORDS || (code.first > 0 && ':' in text.between(code.first - 1, code.first))
        val strong = strongBySentence[sentence]?.takeIf { it.match.last < code.first }
        val direct = forms.holds(code)
        val statedAfterStrong = stated && strong != null && hasOwnWord(code, used)
        return Scored(
            code = code,
            strength = if (statedAfterStrong) STATED else strength(code, direct),
            direct = direct,
            statedAfterIs = statedAfterStrong,
            claims = claims(code, strong),
            distance = around(words.all, code).minOfOrNull { gap(code, it) } ?: Int.MAX_VALUE,
        )
    }

    // The word it follows or stands before. Without either, the one before it and the strong word.
    private fun claims(
        code: Candidate,
        strong: CodeWord?,
    ): List<CodeWord> {
        val sentence = text.words[code.first].sentence
        val beside = around(words.all, code).filter { text.words[it.match.first].sentence == sentence }
        val tied = beside.filter { follows(code, it) }.ifEmpty { beside.filter { leads(code, it) } }
        return tied.ifEmpty { beside.filter { it.match.last < code.first } + listOfNotNull(strong) }
    }

    private fun strength(
        code: Candidate,
        direct: Boolean,
    ): Int {
        val active = around(words.active, code)
        val near = active.filter { gap(code, it) <= CODE_REACH }
        return when {
            direct || isWarnedCode(code) || active.any { follows(code, it) } -> STATED
            active.any { leads(code, it) } -> BEFORE_WORD
            near.any { text.words[it.match.first].sentence == text.words[code.first].sentence } -> SAME_SENTENCE
            near.isNotEmpty() -> OTHER_SENTENCE
            else -> ANYWHERE
        }
    }

    // A warned word makes a code only of the number it states.
    private fun isWarnedCode(code: Candidate): Boolean {
        val warned = around(words.warnings, code).firstOrNull { it.match.last < code.first }
        return warned != null && (follows(code, warned) || afterColon(code, warned))
    }

    // Directly after the code word, or after `is` and the like that follow it.
    private fun follows(
        code: Candidate,
        word: CodeWord,
        links: Set<String> = LINK_WORDS,
    ): Boolean {
        val next = word.match.last + 1
        val joined = code.first == next || (code.first == next + 1 && text.words[next].text in links)
        return joined && text.words[code.first].sentence == text.words[word.match.last].sentence
    }

    // `4821 OTP for`, `4821 is the one time password`.
    private fun leads(
        code: Candidate,
        word: CodeWord,
    ): Boolean {
        val next = code.last + 1
        val stated = word.match.first - next in 0..LONGEST_ARTICLE && text.words[next].text in LINK_WORDS
        val joined = word.match.first == next || stated
        return joined && text.words[code.first].sentence == text.words[word.match.first].sentence
    }

    private fun afterColon(
        code: Candidate,
        word: CodeWord,
    ): Boolean {
        val sameSentence = text.words[code.first].sentence == text.words[word.match.last].sentence
        return sameSentence && colons[code.first] > colons[word.match.last]
    }
}

/** The words between the candidate and the code word. */
internal fun gap(
    code: Candidate,
    word: CodeWord,
): Int = maxOf(code.first - word.match.last - 1, word.match.first - code.last - 1, 0)

// The code words on either side of the candidate. They never overlap, so no others can be nearer.
internal fun around(
    list: List<CodeWord>,
    code: Candidate,
): List<CodeWord> {
    val found = list.binarySearch { if (it.match.first <= code.first) -1 else 1 }
    val next = -found - 1
    return listOfNotNull(list.getOrNull(next - 1), list.getOrNull(next))
}
