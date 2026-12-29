// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import java.time.LocalDate

private const val CODE_REACH = 8

/** Chooses the codes of one message among the numbers that have their shape. */
internal class CodeChoice(
    private val text: MessageText,
    arrival: LocalDate,
) {
    val words = CodeWords(text)
    private val exclusions = CodeExclusions(text, arrival, words)
    private val forms = DirectForms(text)
    private val weak = WeakNumbers(text)
    private val strong = words.all.filter { it.strong && !it.warned }

    fun choose(): List<Candidate> {
        val numbers = numbers()
        val promotion = !words.hasStrong && numbers.none(::isDirect) && isPromotion(text)
        if (promotion) return emptyList()
        val pairing = CodePairing(text, words, forms, weak, numbers)
        val paired = pairing.pairs()
        val codes =
            if (paired.isNotEmpty()) {
                text.withListed(numbers, paired, weak)
            } else {
                val found = nearInSentence(numbers) ?: inAnotherSentence(numbers) ?: warnedOfThis(numbers)
                listOfNotNull(found, found?.let { text.secondUse(it, numbers.associateBy(Candidate::first)) })
            }
        return ordered(codes)
    }

    // What has the shape of a code and may be one. Words from the cut on still count as words.
    private fun numbers(): List<Candidate> {
        val offering = offerSentences(text)
        val left =
            codeCandidates(text)
                .filter { it.last < text.codesUntil }
                .filterNot(exclusions::excludes)
                .filter { code ->
                    val promoted = text.words[code.first].sentence in offering
                    words.hasStrong || isDirect(code) || (!promoted && code.shape != Shape.LETTERS)
                }
        // A number after a bare `order` or `txn` gives way to any other that may be offered.
        val offerable = left.filter { text.isStated(it) || !isUnfit(it) }.toSet()
        return left.filter { code ->
            val reference = exclusions.bareReference(code) ?: return@filter true
            val another = offerable.size > if (code in offerable) 1 else 0
            !another && mayBeCode(code, reference)
        }
    }

    private fun isDirect(code: Candidate): Boolean = forms.nounOf(code) != null

    // A year, a labelled number or a balance is no code unless the message states it as one.
    private fun isUnfit(code: Candidate): Boolean = weak.needsStatement(code) || isBalance(text, code)

    // 5. Within a few words of a code word in its sentence: the nearest one.
    private fun nearInSentence(numbers: List<Candidate>): Candidate? =
        nearest(numbers.filterNot(::isUnfit), words.active) { code, word ->
            text.words[word.match.first].sentence == text.words[code.first].sentence && gap(code, word) <= CODE_REACH
        }

    // 6. In another sentence, with a strong word, where it stands like a code.
    private fun inAnotherSentence(numbers: List<Candidate>): Candidate? =
        nearest(numbers.filter { !isUnfit(it) && text.standsAlone(it, words.all, byProof = true) }, strong) { _, _ ->
            true
        }

    // `Do not share this OTP. 482915`: nothing but warnings, and one number they can mean. They mean it
    // when a warning speaks of this code, or a label of proof stands before it.
    private fun warnedOfThis(numbers: List<Candidate>): Candidate? {
        val only =
            numbers
                .singleOrNull()
                ?.takeIf { words.meansStated(text.afterStatingLabel(it)) && !isPromotion(text) }
                ?: return null
        val account = !text.beginsSentence(only) && weak.speaksOfAccount(only)
        val standing = text.standsAlone(only, words.all, byProof = true)
        val fits = only.shape.plain && !isUnfit(only) && !account && standing
        return only.takeIf { fits && exclusions.bareReference(it) == null }
    }

    // RULE-20: a direct form, then one stated after a strong word, then the nearest, then the first.
    private fun ordered(codes: List<Candidate>): List<Candidate> =
        codes
            .sortedWith(
                compareByDescending<Candidate>(::isDirect)
                    .thenByDescending { text.isStated(it) && strongBefore(it, it.first) }
                    .thenBy { code -> around(words.all, code).minOfOrNull { gap(code, it) } ?: Int.MAX_VALUE }
                    .thenBy { it.first },
            ).distinctBy { it.value }

    // Whether a strong word stands before the word at [index] in the sentence of [code].
    private fun strongBefore(
        code: Candidate,
        index: Int,
    ): Boolean {
        val sentence = text.words[code.first].sentence
        return strong.any { it.match.last < index && text.words[it.match.first].sentence == sentence }
    }

    // RULE-19: alone, it is a code only after a strong word, with `txn` or a colon.
    private fun mayBeCode(
        code: Candidate,
        reference: Int,
    ): Boolean {
        val colon = ':' in text.between(reference, code.first)
        return strongBefore(code, reference) && (text.words[reference].text == "txn" || colon)
    }
}

private fun isPromotion(text: MessageText): Boolean = hasOfferWording(text) || hasOfferSignal(text)
