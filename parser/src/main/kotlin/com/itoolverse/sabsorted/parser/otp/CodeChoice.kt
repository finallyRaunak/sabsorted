// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import java.time.LocalDate

/** Chooses the codes of one message among the numbers that have their shape. */
internal class CodeChoice(
    private val text: MessageText,
    arrival: LocalDate,
) {
    val words = CodeWords(text)
    private val exclusions = CodeExclusions(text, arrival, words.hasStrong)
    private val strengths = CodeStrength(text, words)
    private val strong = words.all.filter { it.strong && !it.warned }

    fun choose(): List<Candidate> {
        // Words from the cut on still count as words, but their numbers are never offered.
        val left = codeCandidates(text).filter { it.last < text.codesUntil }.filterNot(exclusions::excludes)
        val scored = left.map(strengths::score)
        val offerable = withoutReferences(scored.filter(::mayBeOffered))
        val promotion = !words.hasStrong && offerable.none { it.direct } && isPromotion(text)
        val best = if (promotion) emptyList() else withListed(scored, strongest(offerable))
        val chosen = best.ifEmpty { warnedOfThis(left) }
        return chosen
            .sortedWith(
                compareByDescending<Scored> { it.direct }
                    .thenByDescending { it.statedAfterIs }
                    .thenBy { it.distance }
                    .thenBy { it.code.first },
            ).map { it.code }
            .distinctBy { it.value }
    }

    private fun mayBeOffered(scored: Scored): Boolean {
        val reached = scored.strength < ANYWHERE || words.hasStrong
        val believed = scored.code.shape != Shape.LETTERS || words.hasStrong || scored.direct
        return reached && believed && statedEnough(scored)
    }

    // A year or a labelled number is offered only when the message states it as the code.
    private fun statedEnough(scored: Scored): Boolean =
        scored.strength <= BEFORE_WORD || !needsStatement(text, scored.code)

    // A number after a bare `order` or `txn` gives way to any other that may be offered.
    private fun withoutReferences(offerable: List<Scored>): List<Scored> =
        offerable.filter {
            val reference = exclusions.bareReference(it.code)
            reference == null || (offerable.size == 1 && mayBeCode(it.code, reference))
        }

    // Only the numbers of the best strength, with those listed beside them.
    private fun strongest(offerable: List<Scored>): List<Scored> {
        // A prefixed or letter code that is only near gives way to a plain number.
        val plain = offerable.any { it.code.shape.plain }
        val shaped =
            offerable.filter {
                !plain || it.code.shape.plain || it.strength <= BEFORE_WORD || it.statedAfterIs
            }
        val best = shaped.minOfOrNull { it.strength }
        val chosen = shaped.filter { it.strength == best }
        return if (best == ANYWHERE) chosen.sortedBy { distanceToStrong(it.code) }.take(1) else chosen
    }

    // `Your codes: 4417, 5521`: a number listed beside an offered one is offered too.
    private fun withListed(
        scored: List<Scored>,
        chosen: List<Scored>,
    ): List<Scored> {
        val offered = chosen.map { it.code }.toSet()
        val taken = BooleanArray(scored.size) { scored[it].code in offered }
        for (at in 1 until scored.size) {
            taken[at] = taken[at] || (taken[at - 1] && listed(scored[at - 1], scored[at]))
        }
        for (at in scored.size - 2 downTo 0) {
            taken[at] = taken[at] || (taken[at + 1] && listed(scored[at], scored[at + 1]))
        }
        return scored.filterIndexed { at, _ -> taken[at] }
    }

    private fun listed(
        left: Scored,
        right: Scored,
    ): Boolean = text.onlyJoiners(left.code.last, right.code.first) && statedEnough(left) && statedEnough(right)

    // `Do not share this OTP. 482915`: nothing but warnings, and one number they can mean.
    private fun warnedOfThis(left: List<Candidate>): List<Scored> {
        val only = left.singleOrNull()?.takeIf { words.warnsOfThisCode && !isPromotion(text) } ?: return emptyList()
        val offered = only.shape.plain && !needsStatement(text, only) && exclusions.bareReference(only) == null
        return if (offered) listOf(strengths.score(only)) else emptyList()
    }

    private fun distanceToStrong(code: Candidate): Int = around(strong, code).minOf { gap(code, it) }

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
}

private fun isPromotion(text: MessageText): Boolean = hasOfferWording(text) || hasOfferSignal(text)
