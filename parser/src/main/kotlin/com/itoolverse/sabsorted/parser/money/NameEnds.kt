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

// What may stand between one of those and the balance: `Total Avl Bal`.
private val TOWARDS_BALANCE = words("avl avbl avail available net a/c credit")

// `Avail Rs 9` states what is left as well.
private val LEFT = words("avail available")
private val MONEY = words("rs inr ₹ रु")

// These end a name when their number follows, however long it is.
private val BEFORE_NUMBER = words("mob mobile info ph")
private val NUMBER_OF = words("no number")
private val BANKING = words("bkg banking")

// A line that goes on to one of these asks for something, unless the payment's own details, or `Not you?`, come first.
private val ACTIONS = words("call sms visit click login dial reply")
private val DETAILS = words("ref refno upi not")
private val HELP = words("queries query help support dispute assistance")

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

// Far enough for `Total Avbl Net Bal` and for a label before its number.
private const val LOOK_AHEAD = 30

private val SPENDING = words("खर्च kharch kharcha")

// No name starts beside `link par` or `number par`.
private val NEVER_BEFORE_PAR =
    words("card link number time website mobile app sms phone कार्ड लिंक नंबर समय वेबसाइट मोबाइल ऐप")

// The next few words of the line, without their points and colons.
private fun following(rest: String): List<String> =
    rest
        .substringBefore('\n')
        .take(LOOK_AHEAD)
        .split(' ', '.', ':')
        .filter { it.isNotEmpty() }
        .map(TextFolding::lower)

private fun endsBalance(
    word: String,
    following: List<String>,
): Boolean {
    val held = following.firstOrNull { it !in TOWARDS_BALANCE }?.trimEnd { !it.isLetter() } in BALANCE
    val money = following.firstOrNull()?.takeWhile { !it.isDigit() } in MONEY
    return (word in BEFORE_BALANCE && held) || (word in LEFT && money)
}

private fun endsBeforeNumber(
    word: String,
    following: List<String>,
): Boolean {
    val next = following.firstOrNull { it !in NUMBER_OF }.orEmpty()
    return word in BEFORE_NUMBER && (next in BANKING || next.any(Char::isDigit))
}

/** Where the words of a name begin and end. */
internal object NameEnds {
    fun isPrefix(token: String): Boolean = TextFolding.lower(token) in PREFIXES

    fun ends(
        token: String,
        rest: String,
    ): Boolean {
        val word = TextFolding.lower(token)
        val following = following(rest)
        val next = following.firstOrNull().orEmpty()
        val dash = token != "&" && (token.startsWith('-') || token.none(Char::isLetterOrDigit))
        val inAccount = word == "in" && next in AFTER_IN
        // `Info:` labels what follows it.
        val info = word == "info" && rest.startsWith(':')
        val labels = endsBalance(word, following) || endsBeforeNumber(word, following)
        return word in ENDING || dash || labels || inAccount || info || isNumbered(word)
    }

    // With [ownSentence], as after `At`, only the sentence of the name, up to a footer such as
    // `For queries call`, can ask for something. After `To` the whole line can.
    fun asksForAction(
        rest: String,
        ownSentence: Boolean,
    ): Boolean {
        val sentence =
            if (ownSentence) rest.substringBefore(". ").substringBefore("! ").substringBefore("? ") else rest
        val words = sentence.split(' ', ',', '.', ':', '(', ')', ';', '!', '-').map(TextFolding::lower)
        val footer =
            words.zipWithNext().indexOfFirst { (word, next) -> ownSentence && word == "for" && next in HELP }
        val asking = if (footer < 0) words else words.take(footer)
        val first = asking.firstOrNull { it in ACTIONS || it in DETAILS || it.any(Char::isDigit) }
        return first in ACTIONS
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
