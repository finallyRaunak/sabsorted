// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.CodeResult
import com.itoolverse.sabsorted.parser.FoundCode
import com.itoolverse.sabsorted.parser.text.MessageText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val CODE_REACH = 8
private const val LONGEST_ARTICLE = 2

/**
 * The codes of a message (section 5 of the sorting rules). It needs nothing but the text, so the
 * quick check and full sorting call the same function and find the same codes.
 */
internal fun findCodes(
    text: MessageText,
    receivedAt: Instant,
    zone: ZoneId,
): CodeResult {
    val finder = CodeFinder(text, receivedAt.atZone(zone).toLocalDate())
    val chosen = finder.choose()
    val words = finder.words
    if (chosen.isEmpty()) return CodeResult(emptyList(), words.hasStrong, null)
    val validity = validityOf(text, receivedAt, zone)
    val codes =
        chosen.map { code ->
            val label = if (chosen.size > 1) labelOf(text, code, words) else null
            FoundCode(code.value, label, validity.expiresAt, validity.stated)
        }
    return CodeResult(codes, true, purposeOf(text, chosen.first(), words, chosen))
}

/** A candidate with what speaks for it. */
@Suppress("LongParameterList") // One value for each thing that speaks for a candidate.
private class Scored(
    val code: Candidate,
    val direct: Boolean,
    /** Stands where a value is stated: after a code word, or after `is` or `:`. */
    val linked: Boolean,
    val statedAfterIs: Boolean,
    val distance: Int,
    val near: Boolean,
    val sameSentence: Boolean,
) {
    val passes: Boolean get() = direct || near
}

private class CodeFinder(
    private val text: MessageText,
    arrival: LocalDate,
) {
    val words = CodeWords(text)
    private val exclusions = CodeExclusions(text, arrival, words.hasStrong)
    private val forms = DirectForms(text)
    private val strongSentences =
        words.all
            .filter { it.strong && !it.warned }
            .map { text.words[it.match.first].sentence }
            .toSet()

    // How many colons stand before each word.
    private val colons =
        IntArray(text.words.size).also { counts ->
            for (at in 1 until counts.size) {
                counts[at] = counts[at - 1] + if (':' in text.between(at - 1, at)) 1 else 0
            }
        }

    fun choose(): List<Candidate> {
        val scored = survivors().map(::score)
        if (!words.hasStrong && scored.none { it.direct } && hasOfferWording(text)) return emptyList()
        val passing = scored.filter { it.passes && (it.code.shape != Shape.LETTERS || words.hasStrong || it.direct) }
        val chosen = if (passing.isEmpty() && words.hasStrong) listOfNotNull(nearest(scored)) else believed(passing)
        return chosen
            .sortedWith(
                compareByDescending<Scored> { it.direct }
                    .thenByDescending { it.statedAfterIs }
                    .thenBy { it.distance }
                    .thenBy { it.code.first },
            ).map { it.code }
            .filter { it.last < text.codesUntil }
            .distinctBy { it.value }
    }

    // What no exclusion rules out, with the numbers after a bare `order` or `txn` settled.
    private fun survivors(): List<Candidate> {
        val left = codeCandidates(text).filterNot(exclusions::excludes)
        return left.filter { code ->
            val reference = exclusions.bareReference(code)
            reference == null || (left.size == 1 && mayBeCode(code, reference))
        }
    }

    // RULE-19: alone, it is a code only after a strong word, with `txn` or a colon.
    private fun mayBeCode(
        code: Candidate,
        reference: Int,
    ): Boolean {
        val sentence = text.words[reference].sentence
        val strongBefore =
            words.all.any {
                it.strong && !it.warned && it.match.last < reference && text.words[it.match.first].sentence == sentence
            }
        val colon = ':' in text.between(reference, code.first)
        return strongBefore && (text.words[reference].text == "txn" || colon)
    }

    // Drops what only looks like a code when something better is there.
    private fun believed(passing: List<Scored>): List<Scored> {
        val plain = passing.any { it.code.shape.plain }
        val shaped = passing.filter { !plain || it.code.shape.plain || it.direct || it.linked }
        val sure = shaped.any { it.direct || it.linked }
        return shaped.filter { !sure || it.direct || it.linked || it.sameSentence }
    }

    private fun nearest(scored: List<Scored>): Scored? {
        val plain = scored.filter { it.code.shape.plain }.ifEmpty { scored }
        val strong = words.all.filter { it.strong && !it.warned }
        return plain.minByOrNull { candidate -> around(strong, candidate.code).minOf { gap(candidate.code, it) } }
    }

    private fun score(code: Candidate): Scored {
        val sentence = text.words[code.first].sentence
        val active = around(words.active, code)
        val warned = around(words.warnings, code).firstOrNull { it.match.last < code.first }
        val warnedDirectly = warned != null && (follows(code, warned) || afterColon(code, warned))
        val previous =
            text.words
                .getOrNull(code.first - 1)
                ?.takeIf { it.sentence == sentence }
                ?.text
        val stated = previous in LINK_WORDS || (code.first > 0 && ':' in text.between(code.first - 1, code.first))
        val named = around(words.all, code)
        return Scored(
            code = code,
            direct = forms.holds(code),
            linked =
                warnedDirectly ||
                    active.any { follows(code, it) || leads(code, it) } ||
                    (stated && sentence in strongSentences),
            statedAfterIs = stated && sentence in strongSentences,
            distance = named.minOfOrNull { gap(code, it) } ?: Int.MAX_VALUE,
            near = warnedDirectly || active.any { gap(code, it) <= CODE_REACH },
            sameSentence =
                active.any { gap(code, it) <= CODE_REACH && text.words[it.match.first].sentence == sentence },
        )
    }

    // Directly after the code word, or after `is` and the like that follow it.
    private fun follows(
        code: Candidate,
        word: CodeWord,
    ): Boolean {
        val next = word.match.last + 1
        val joined = code.first == next || (code.first == next + 1 && text.words[next].text in LINK_WORDS)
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

private fun gap(
    code: Candidate,
    word: CodeWord,
): Int = maxOf(code.first - word.match.last - 1, word.match.first - code.last - 1, 0)

// The code words on either side of the candidate. They never overlap, so no others can be nearer.
private fun around(
    list: List<CodeWord>,
    code: Candidate,
): List<CodeWord> {
    val found = list.binarySearch { if (it.match.first <= code.first) -1 else 1 }
    val next = -found - 1
    return listOfNotNull(list.getOrNull(next - 1), list.getOrNull(next))
}
