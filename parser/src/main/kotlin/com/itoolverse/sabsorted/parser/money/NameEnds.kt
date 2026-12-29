// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.TextFolding

// Where a name ends, after `to`, `at`, `towards` or `from`.
private val ENDING =
    words(
        "on ref refno balance bal avl via by using through thru upi dated date not if is has was will " +
            "successful successfully success failed declined completed done went debited credited received " +
            "for from to at towards with umrn imps neft rtgs utr rrn please pls call sms dial ko se ka ke ki " +
            "hai hua hue par को से पर का के की है txn transaction reference id no avbl check download thank thanks " +
            "visit",
    )

// These end a name only as the start of a balance or a limit: `Hotel Clear Water` is one name.
private val BEFORE_BALANCE = words("current clear clr total mob updated available avail")
private val BALANCE = words("bal balance limit lmt")

// `in your a/c` ends a name; `in` alone may be part of one.
private val AFTER_IN = words("your a/c account ac card upi the aapke आपके")

private val PREFIXES = words("vpa")
internal val TITLES = words("m/s mr mrs ms dr st sri smt pvt ltd co")

private val COMPANY = words("pvt ltd co")

// What closes a company's name, so nothing after it belongs to it.
private val LAST_PART = words("ltd")

// A reference label may have its number joined on: `Ref.No.45`.
private val REFERENCE_LABELS = words("txn ref refno utr rrn id no upi")
private const val REFERENCE_DIGITS = 4

private val SPENDING = words("खर्च kharch kharcha")

// No name starts beside `link par` or `number par`.
private val NEVER_BEFORE_PAR =
    words("card link number time website mobile app sms phone कार्ड लिंक नंबर समय वेबसाइट मोबाइल ऐप")

/** Where the words of a name begin and end. */
internal object NameEnds {
    fun isPrefix(token: String): Boolean = TextFolding.lower(token) in PREFIXES

    fun ends(
        token: String,
        rest: String,
    ): Boolean {
        val word = TextFolding.lower(token)
        val next = TextFolding.lower(rest.trimStart(' ', ':').takeWhile { it != ' ' })
        val dash = token != "&" && (token.startsWith('-') || token.none(Char::isLetterOrDigit))
        val balance = word in BEFORE_BALANCE && next.trimEnd('.', ':') in BALANCE
        val inAccount = word == "in" && next in AFTER_IN
        // `Info:` labels what follows it.
        val info = word == "info" && rest.startsWith(':')
        return word in ENDING || dash || balance || inAccount || info || isNumbered(word)
    }

    // A handle may hold any digits.
    private fun isNumbered(word: String): Boolean {
        val digits = '@' !in word && word.count(Char::isDigit) >= REFERENCE_DIGITS
        return digits || word.split('.', '-', '/').first() in REFERENCE_LABELS
    }

    fun startsBefore(token: String): Boolean =
        token != "&" && (TextFolding.lower(token) in BEFORE_NAME || token.none(Char::isLetter))

    fun isBeforePar(token: String): Boolean = TextFolding.lower(token) !in NEVER_BEFORE_PAR

    fun isSpending(token: String): Boolean = TextFolding.lower(token) in SPENDING

    fun isShortened(token: String): Boolean = TextFolding.lower(token).dropLast(1).substringAfterLast('.') in COMPANY

    fun closes(token: String): Boolean = TextFolding.lower(token).trimEnd('.').substringAfterLast('.') in LAST_PART

    // `M.G.` and `Mr.` keep their points.
    fun keepsPoint(token: String): Boolean {
        val word = TextFolding.lower(token.dropLast(1))
        return word in TITLES || word.length == 1 || word.getOrNull(word.length - 2) == '.'
    }
}
