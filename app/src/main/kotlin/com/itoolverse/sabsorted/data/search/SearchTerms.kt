// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What typed words ask for. They are prepared the same way as the text in the index.

// Named for the function; the class is only its answer.
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename")

package com.itoolverse.sabsorted.data.search

// In typed text a run stands on its own: `xx1234` is one word.
private val TYPED_RUN = Regex("""(?<![\p{L}\p{M}\p{N}])$NUMBER_RUN(?![\p{L}\p{M}\p{N}])""")

// `XX1234`, `Rs500`, `INR500Dr` and `500Cr`.
private val MARKED_DIGITS = Regex("""(?:x+|rs|inr)(\d+)(?:cr|dr)?|(\d+)(?:rs|inr|cr|dr)""")

// Words for rupees. Before a typed number they are not asked for, as a text may write `₹` or `INR` instead.
private val CURRENCY = setOf("rs", "inr")

// `0`, the area code and the local number of a landline of India.
private const val TRUNK_DIGITS = SHORT_DIGITS + 1

/**
 * A thing typed: it is found when all words of one of [ways] are. Only letters, marks and digits are in them.
 * Holds what was typed, so it is never shown.
 */
internal class Term(
    val ways: List<List<String>>,
) {
    override fun toString() = "Term(content hidden)"
}

/** What [typed] asks for, one term for each thing that must be found. */
internal fun searchTerms(typed: String): List<Term> {
    val text = prepare(typed).text
    val terms = mutableListOf<Term>()
    var done = 0
    TYPED_RUN.findAll(text).forEach { run ->
        terms += splitWords(text.substring(done, run.range.first)).map(::wordTerm)
        terms += numberTerms(run.value)
        done = run.range.last + 1
    }
    terms += splitWords(text.substring(done)).map(::wordTerm)
    return terms.filterIndexed { at, term -> !(term.isCurrency() && terms.getOrNull(at + 1)?.isNumber() == true) }
}

private fun Term.isCurrency() = ways.singleOrNull()?.singleOrNull() in CURRENCY

private fun Term.isNumber(): Boolean {
    val word = ways.first().first()
    return word.first().isDigit()
}

private fun wordTerm(word: String): Term {
    val digits = MARKED_DIGITS.matchEntire(word)?.destructured?.let { (after, before) -> after + before }
    return Term(listOf(listOf(digits ?: word)))
}

// A run as long as a phone number may be one number or several, so both are accepted.
private fun numberTerms(run: String): List<Term> {
    val parts = splitWords(run)
    val digits = parts.joinToString("")
    if (digits.length !in PHONE_DIGITS) return parts.map(::wordTerm)
    val short = digits.takeLast(SHORT_DIGITS).takeIf { isPhone(digits, hasPlus = '+' in run) }
    return listOf(Term(listOfNotNull(short?.let(::listOf), listOf(digits), parts).distinct()))
}

private fun isPhone(
    digits: String,
    hasPlus: Boolean,
): Boolean {
    // Where a mobile number of India starts, after nothing or `91`.
    fun mobileAt(start: Int) = digits.length == start + SHORT_DIGITS && digits[start] in '6'..'9'
    return (hasPlus && digits.length > SHORT_DIGITS) ||
        mobileAt(0) ||
        (digits.startsWith("0") && digits.length == TRUNK_DIGITS) ||
        (digits.startsWith("91") && mobileAt(2))
}
