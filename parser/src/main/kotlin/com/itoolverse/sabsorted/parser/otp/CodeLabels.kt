// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.TextFolding

// What may stand before a colon for the number after it to be a code, though no code word does.

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

// Labels that speak of proving who you are. They are no code words of their own.
private val PROVING =
    Phrases(
        "verification",
        "verify",
        "login",
        "log in",
        "log-in",
        "sign in",
        "sign-in",
        "authentication",
        "access",
        "activation",
        "registration",
        "password",
        "सत्यापन",
        "वेरिफिकेशन",
        "लॉगिन",
        "लॉग इन",
        "साइन इन",
        "पासवर्ड",
        "पंजीकरण",
    )
private const val LONGEST_PROOF = 2

// Words that say to type the number or hand it over. `share` and `use` alone are said of too much else.
private val TELLING =
    Phrases(
        "enter",
        "use this number",
        "use this code",
        "use the number",
        "use the code",
        "share with",
        "share this with",
        "share it with",
        "share code with",
        "share this code with",
        "share the code with",
        "साथ साझा",
        "saath share",
        "sath share",
        "दर्ज",
        "डाल~",
        "darj",
        "daal~",
        "dal~",
    )

// With one of these in the clause the number is not to be typed or handed over, or is another thing.
private val NOT_TOLD =
    words("not never don't dont na mat न ना मत नहीं call dial coupon promo offer discount referral")

// Labels that name their own number whatever is said before them.
private val OWN_LABELS = words("terminal report ref customer helpline route id")

private const val CLAUSE_REACH = 6
private const val BREAKS = ",;|("

/** Whether a label of proof, or words of use in its clause, stand before the colon before [code]. */
internal fun MessageText.afterStatingLabel(code: Candidate): Boolean {
    if (code.first == 0 || ':' !in between(code.first - 1, code.first)) return false
    var label = code.first - 1
    if (words[label].text in LINK_WORDS) label--
    val proof = (label downTo label - LONGEST_PROOF + 1).any { PROVING.at(this, it)?.last == label }
    return proof || isTold(label)
}

// `Share with agent: 4417`, but not `Share feedback: 48291` or `Do not enter this: 338812`.
private fun MessageText.isTold(label: Int): Boolean {
    if (label < 0 || words[label].text in OWN_LABELS) return false
    var first = label
    while (first > 0 && label - first < CLAUSE_REACH && sameClause(first - 1, label)) first--
    val clause = first..label
    return clause.none { words[it].text in NOT_TOLD } && clause.any { TELLING.at(this, it) != null }
}

private fun MessageText.sameClause(
    index: Int,
    label: Int,
): Boolean = words[index].sentence == words[label].sentence && between(index, index + 1).none { it in BREAKS }
