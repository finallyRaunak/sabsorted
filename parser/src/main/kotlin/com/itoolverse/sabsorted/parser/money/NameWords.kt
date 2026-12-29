// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.TextFolding

internal const val LONGEST_NAME = 40

private fun words(list: String): Set<String> = list.split(" ").map { TextFolding.lower(TextFolding.fold(it)) }.toSet()

// Where a name ends, after `to`, `at`, `towards` or `from`.
private val ENDING =
    words(
        "on ref refno balance bal avl via by using through thru upi dated date info not if is has was will " +
            "successful successfully success failed declined completed done went debited credited received " +
            "for from to at towards with umrn imps neft rtgs utr rrn please pls call sms dial ko se ka ke ki " +
            "hai hua hue par को से पर का के की है",
    )

// `in your a/c` ends a name; `in` alone may be part of one.
private val AFTER_IN = words("your a/c account ac card upi the aapke आपके")

// What stands before a name in Hindi and Hinglish and is not part of it.
private val BEFORE_NAME =
    words(
        "se ne ko me mein par ka ke ki hai aaj kal aap aapne aapke aapka aapki aapko humne apne kisi payment " +
            "rs inr rupees upi atm card a/c account bank wallet khata khate khaata khaate से ने को में पर का " +
            "के की है आज कल आप आपने आपके आपका आपकी आपको हमने अपने किसी सभी इस उस जिस भुगतान रुपये रु राशि " +
            "खाते खाता बैंक कार्ड यूपीआई वॉलेट",
    )

// A name holding one of these is an account, a label or a bank.
private val NEVER =
    words(
        "your you our us my self this available balance bal avl limit account a/c ac acct card wallet bank " +
            "atm upi neft imps rtgs netbanking pos beneficiary merchant payee customer vpa xx aap aapke aapka " +
            "aapko आप आपके आपका आपको खाते खाता बैंक बकाया",
    )

// Banks that are called by their letters.
private val BANKS = words("sbi hdfc icici axis kotak pnb bob idfc indusind canara rbl idbi")

// The first word of an instruction, which all capitals would pass off as a name.
private val NOT_FIRST =
    words(
        "a an any all avoid stay stop block report know view pay check continue keep get register enjoy claim update " +
            "verify apply activate dispute confirm cancel complete recharge renew track see manage help " +
            "prevent secure earn win save",
    )

private val PREFIXES = words("vpa")
private val TITLES = words("m/s mr mrs ms dr st sri smt")
private val JOINERS = words("and of the &")

// Words of what is being paid for. A Hindi verb before `को`, as in `भरने को`, ends the same way.
private val NOT_HINDI_NAMES = words("बिल बिजली रिचार्ज किस्त शुल्क भुगतान")
private val HINDI_VERB_ENDINGS = listOf("ने", "ना")
private const val SHORTEST_VERB = 4

private const val DEVANAGARI_FIRST = 'ऀ'
private const val DEVANAGARI_LAST = 'ॿ'
private const val LONGEST_HINDI = 3

private fun isMasked(word: String): Boolean = word.startsWith("**") || (word.startsWith("xx") && word.last().isDigit())

/** Which runs of characters may be a name, or part of one. */
internal object NameWords {
    fun isPrefix(token: String): Boolean = TextFolding.lower(token) in PREFIXES

    fun ends(
        token: String,
        rest: String,
    ): Boolean {
        val word = TextFolding.lower(token)
        val next = TextFolding.lower(rest.trimStart().takeWhile { it != ' ' })
        val dash = token.startsWith('-') || token.none(Char::isLetterOrDigit)
        return word in ENDING || dash || (word == "in" && next in AFTER_IN)
    }

    fun startsBefore(token: String): Boolean = TextFolding.lower(token) in BEFORE_NAME || token.none(Char::isLetter)

    // `M.G.` and `Mr.` keep their points.
    fun keepsPoint(token: String): Boolean {
        val word = TextFolding.lower(token.dropLast(1))
        return word in TITLES || word.length == 1 || word.getOrNull(word.length - 2) == '.'
    }

    fun isName(tokens: List<String>): Boolean {
        val length = tokens.sumOf { it.length } + tokens.size - 1
        val lower = tokens.map(TextFolding::lower)
        val parts = lower.flatMap { it.split('-', '_', '*', '/', '.') }
        val refused =
            length > LONGEST_NAME ||
                tokens.first().none(Char::isLetter) ||
                lower.first() in NOT_FIRST ||
                lower.joinToString(" ") in BANKS ||
                lower.any { it in NEVER } ||
                parts.any { it in NEVER && it.length > 2 } ||
                lower.any(::isMasked)
        return !refused && isWritten(tokens)
    }

    // A handle, a run of Hindi words, or words that each start with a capital or a figure.
    private fun isWritten(tokens: List<String>): Boolean {
        val handle = tokens.size == 1 && '@' in tokens.first()
        val hindi = tokens.all { token -> token.any { it in DEVANAGARI_FIRST..DEVANAGARI_LAST } }
        return when {
            handle -> true
            tokens.any { '@' in it || hasPointInside(it) } -> false
            hindi -> isHindiName(tokens)
            else -> !tokens.first().first().isLowerCase() && tokens.all(::isCapitalised)
        }
    }

    private fun isHindiName(tokens: List<String>): Boolean =
        tokens.size <= LONGEST_HINDI &&
            tokens.none { it in BEFORE_NAME || it in NOT_HINDI_NAMES || isVerb(it) }

    private fun isVerb(token: String): Boolean =
        token.length >= SHORTEST_VERB && HINDI_VERB_ENDINGS.any(token::endsWith)

    private fun isCapitalised(token: String): Boolean = !token.first().isLowerCase() || token in JOINERS

    // `shop.example` is an address, `M.G.` is not.
    private fun hasPointInside(token: String): Boolean =
        token.split('.').dropLast(1).any { it.length > 1 && TextFolding.lower(it) !in TITLES }
}
