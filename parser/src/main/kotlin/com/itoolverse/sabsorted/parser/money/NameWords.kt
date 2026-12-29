// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.TextFolding

internal const val LONGEST_NAME = 40

internal fun words(list: String): Set<String> = list.split(" ").map { TextFolding.lower(TextFolding.fold(it)) }.toSet()

// What stands before a name in Hindi and Hinglish and is not part of it.
internal val BEFORE_NAME =
    words(
        "se ne ko me mein par ka ke ki hai aaj kal aap aapne aapke aapka aapki aapko apke apka apki humne apne kisi " +
            "payment hain gaye gaya gayi " +
            "rs inr rupees upi atm card a/c account bank wallet khata khate khaata khaate से ने को में पर का " +
            "के की है आज कल आप आपने आपके आपका आपकी आपको हमने अपने किसी सभी इस उस जिस भुगतान रुपये रुपया रू रु राशि " +
            "खाते खाता बैंक कार्ड यूपीआई वॉलेट और सफलतापूर्वक सुबह शाम अभी द्वारा कुल zyada jaankari kharcha " +
            "kharch खर्च",
    )

// A name holding one of these is an account, a label or a bank.
private val NEVER =
    words(
        "your you our us my self this available balance bal avl limit account a/c ac acct card wallet bank " +
            "atm upi neft imps rtgs netbanking pos beneficiary merchant payee customer vpa xx aap aapke aapka " +
            "aapko aapki apke apka apki आप आपके आपका आपकी आपको खाते खाता अकाउंट बैंक बकाया",
    )

// Banks that are called by their letters.
private val BANKS = words("sbi hdfc icici axis kotak pnb bob idfc indusind canara rbl idbi federal")

// The first word of an instruction, which all capitals would pass off as a name.
private val NOT_FIRST =
    words(
        "a an any all unsubscribe avoid stay stop block unblock report raise lodge deactivate disable deregister " +
            "know view pay check continue keep get register " +
            "enjoy claim update verify apply activate dispute confirm cancel complete recharge renew track see " +
            "manage help prevent secure earn win save team टीम switch",
    )

// What a card spend is said to be `पर` or `par`, which names no shop.
private val NOT_SPENT_AT = words("ऑनलाइन emi किस्तों एटीएम")
private val NOT_SPENT_AT_LAST = words("तौर रूप सीमा क्लिक मौके मौका")
private val COUNTER = words("स्टोर काउंटर")

// These alone are a time zone, a label or a currency marker.
private val NOT_NAMES = words("ist time rs inr ₹ रु रू")

// Words of what is being paid for. A Hindi verb before `को`, as in `भरने को`, ends the same way.
private val NOT_HINDI_NAMES = words("बिल बिजली रिचार्ज किस्त शुल्क भुगतान")
private val HINDI_VERB_ENDINGS = listOf("ने", "ना")
private const val SHORTEST_VERB = 4

// Names of shops and families that end as a verb does.
private val NAMES_AS_VERBS = words("किराना खजाना खन्ना सक्सेना मीना रैना सोना")

private const val DEVANAGARI_FIRST = 'ऀ'
private const val DEVANAGARI_LAST = 'ॿ'
private const val LONGEST_HINDI = 2
private val JOINERS = words("and of the &")

private fun isMasked(word: String): Boolean = word.startsWith("**") || (word.startsWith("xx") && word.last().isDigit())

/** Whether a run of words is a name. */
internal object NameWords {
    fun isName(tokens: List<String>): Boolean {
        val length = tokens.sumOf { it.length } + tokens.size - 1
        val lower = tokens.map(TextFolding::lower)
        val parts = lower.flatMap { it.split('-', '_', '*', '/', '.') }
        val refused =
            length > LONGEST_NAME ||
                tokens.first().none(Char::isLetter) ||
                opensBadly(lower) ||
                lower.all { it.trimEnd('.') in NOT_NAMES } ||
                "ist" in lower ||
                lower.joinToString(" ") in BANKS ||
                lower.any { it in NEVER } ||
                parts.any { it in NEVER && it.length > 2 } ||
                lower.any(::isMasked)
        return !refused && isWritten(tokens)
    }

    fun isShop(name: String): Boolean {
        val parts = name.split(' ').map(TextFolding::lower)
        val other = parts.any { it in NOT_SPENT_AT } || parts.last() in NOT_SPENT_AT_LAST
        return !other && !parts.containsAll(COUNTER)
    }

    // An instruction, or a `&` that joins no second name.
    private fun opensBadly(lower: List<String>): Boolean {
        val instruction = lower.first() in NOT_FIRST && lower.getOrNull(1) != "&"
        val joinsNothing = lower.zipWithNext().any { (word, next) -> word == "&" && next in NOT_FIRST }
        return instruction || joinsNothing || lower.last() == "&"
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
        token.length >= SHORTEST_VERB && token !in NAMES_AS_VERBS && HINDI_VERB_ENDINGS.any(token::endsWith)

    private fun isCapitalised(token: String): Boolean = !token.first().isLowerCase() || token in JOINERS

    // `shop.example` is an address, `M.G.` is not.
    private fun hasPointInside(token: String): Boolean =
        token.split('.').dropLast(1).any { it.length > 1 && TextFolding.lower(it) !in TITLES }
}
