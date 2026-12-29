// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.otp.CodeWord
import com.itoolverse.sabsorted.parser.otp.CodeWords
import com.itoolverse.sabsorted.parser.otp.USE
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// `OTP for purchase of Rs 500`: the code is asked for, and the money has not moved (RULE-27).

// The names of a payment. A past form, such as `debited`, tells of one that was made.
private val CARD_WORDS = setOf("card", "कार्ड")
private val PAYMENT_NOUNS =
    setOf("purchase", "txn", "transaction", "trxn", "withdrawal", "wdl", "transfer", "payment", "debit", "credit")
private val TIES = setOf("for", "to", "of")
private const val TIE_REACH = 3

// `to authorise`, `confirm the payment`, `approve karne ke liye`. A past form, such as `approved`, asks nothing.
private val ASKS =
    Phrases(
        "approve",
        "authorise",
        "authorize",
        "confirm",
        "complete",
        "to pay",
        "to make",
        "पुष्टि",
        "मंजूरी",
        "पूरा करने",
        "pura karne",
        "poora karne",
    )

// `payment confirm ho gaya` tells what happened.
private val HAPPENED = setOf("ho", "hua", "हो", "हुआ", "किया", "kiya", "gaya", "गया", "kar", "कर")

// The movement words that are not past forms of their own.
private val NOT_PAST = PAYMENT_NOUNS + setOf("using", "kharch", "kharcha", "खर्च", "डेबिट", "क्रेडिट")
private val WITH_A_CARD = setOf("using", "via")
private val FINISHED =
    setOf("successful", "successfully", "completed", "done", "verified", "authenticated", "approved", "सफल")

// `auth code 482915` after a card payment is its receipt, and nobody is asked for it.
private val RECEIPT_KINDS = setOf("auth", "approval", "authorisation", "authorization")
private val CODE_NOUN = setOf("code")
private val PIN = setOf("pin", "पिन")

// `Keep your PIN safe` and `पिन बदलते रहें` advise, and ask for no code.
private val ADVICE =
    Phrases("safe", "secure", "secret", "change", "बदलें", "बदलते", "सुरक्षित", "badlein", "badalte")

internal class CodeRequests(
    private val text: MessageText,
) {
    // Sentences with a word that asks, that tells what to do with a code, or that advises about one.
    private val askSentences by lazy { sentencesWith(ASKS) }
    private val useSentences by lazy { sentencesWith(USE) }
    private val adviceSentences by lazy { sentencesWith(ADVICE) }

    // Code words that may stand for a code somebody is asked for.
    private val codeWords = CodeWords(text).unwarned.filterNot { isReceipt(it) || isAdvice(it) }

    // Where the first code word of each sentence ends.
    private val firstCodeEnds = firstEnds(codeWords)

    // Sentences that ask for a payment to be approved.
    private val asking by lazy {
        ASKS
            .all(text)
            .filter { codeWords.isNotEmpty() && text.words.getOrNull(it.last + 1)?.text !in HAPPENED }
            .map { sentenceAt(it.first) }
            .toSet()
    }

    // Sentences with a code that pays `using` or `via` a card, and do not say that it went through.
    private val byCard by lazy {
        val cards = sentencesOf { it in CARD_WORDS }
        val codes = firstEnds(codeWords.filterNot(::isPinAtTerminal)).keys
        codes intersect cards intersect sentencesOf { it in WITH_A_CARD } subtract sentencesOf { it in FINISHED }
    }

    // `445566 is your OTP. Purchase of Rs 500 at KARTLY.`: a code is stated, and nothing in the other
    // sentence says that the payment went through.
    private val pending by lazy { statedCodePayments(text, codeWords, FINISHED, HAPPENED) }

    /** The sentences in which a payment is only asked for, so that no date there is the day of one. */
    val sentences: Set<Int> by lazy {
        asking + byCard + pending +
            text.words.indices
                .filter { isTied(Match(it, it)) }
                .map { text.words[it].sentence }
    }

    /** Whether the movement [word] names a payment that a code asks to approve. */
    fun isAsked(word: Match): Boolean {
        val here = text.words[word.first]
        val after = text.words.getOrNull(word.last + 1)?.text
        val open = here.text in NOT_PAST && after !in HAPPENED
        val unfinished = here.sentence in asking || here.sentence in byCard
        return isTied(word) || (open && (unfinished || (here.text in OPEN_NOUNS && here.sentence in pending)))
    }

    // `OTP for purchase of`: the code word stands first, and `for`, `to` or `of` ties the payment to it.
    private fun isTied(word: Match): Boolean {
        val code = firstCodeEnds[text.words[word.first].sentence]
        if (code == null || text.words[word.first].text !in PAYMENT_NOUNS) return false
        return (maxOf(code + 1, word.first - TIE_REACH) until word.first).any { text.words[it].text in TIES }
    }

    // `Purchase of Rs 500 on card XX3456, auth code 482915`, but not `Use auth code 482915 to approve`.
    private fun isReceipt(word: CodeWord): Boolean {
        val at = word.match.first
        val named = text.words[at].text in CODE_NOUN && text.words.getOrNull(at - 1)?.text in RECEIPT_KINDS
        // `auth code for transaction of` says what the code is wanted for.
        if (!named || text.words.getOrNull(word.match.last + 1)?.text in TIES) return false
        val own = sentenceAt(at)
        val paid = text.words.any { it.sentence == own && (it.text in CARD_WORDS || it.text in PAYMENT_NOUNS) }
        return paid && own !in askSentences && own !in useSentences
    }

    private fun isAdvice(word: CodeWord): Boolean {
        val own = sentenceOf(word)
        val advised = own in adviceSentences && own !in askSentences
        return advised && !word.strong && !text.hasNumberNear(word)
    }

    // `Withdrawal using card XX3456 and PIN at ATM`: the PIN was typed there, and none was sent.
    private fun isPinAtTerminal(word: CodeWord): Boolean {
        val own = sentenceOf(word)
        val bare = text.words[word.match.first].text in PIN && own !in useSentences
        return bare && !text.hasNumberNear(word)
    }

    private fun firstEnds(words: List<CodeWord>): Map<Int, Int> =
        words.groupBy(::sentenceOf).mapValues { (_, own) -> own.minOf { it.match.last } }

    private fun sentenceOf(word: CodeWord): Int = sentenceAt(word.match.first)

    private fun sentenceAt(index: Int): Int = text.words[index].sentence

    private fun sentencesWith(phrases: Phrases): Set<Int> = phrases.all(text).map { sentenceAt(it.first) }.toSet()

    private fun sentencesOf(test: (String) -> Boolean): Set<Int> =
        text.words
            .filter { test(it.text) }
            .map { it.sentence }
            .toSet()
}
