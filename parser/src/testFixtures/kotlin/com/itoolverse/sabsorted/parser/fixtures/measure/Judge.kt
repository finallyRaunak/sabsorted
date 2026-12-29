// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Judges one message against its labels. Every count is taken with the number that could have gone
// wrong, so that "n of m" never counts its two halves by different rules.

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.SenderKind
import com.itoolverse.sabsorted.parser.fixtures.corpus.senderKind
import java.time.Duration
import java.time.Instant

internal fun judge(
    run: List<Sorted>,
    codes: Map<String, String>,
): Run {
    val tally = Tally()
    run.forEach { Judged(it, codes, tally).judge() }
    return Run(tally.ids, tally.possible)
}

private class Tally {
    val ids = mutableMapOf<String, MutableList<String>>()
    val possible = mutableMapOf<String, Int>()

    fun check(
        name: String,
        message: LabelledSms,
        chances: Int,
        mistakes: Int,
    ) {
        val languages = listOfNotNull(ALL, key(message.language).takeIf { message.language in LANGUAGES })
        languages.forEach { language ->
            possible.merge("$name.$language", chances, Int::plus)
            repeat(mistakes) { ids.getOrPut("$name.$language") { mutableListOf() }.add(message.id) }
        }
    }
}

private class Judged(
    private val sorted: Sorted,
    private val brandCodes: Map<String, String>,
    private val tally: Tally,
) {
    private val message = sorted.message
    private val result = sorted.result
    private val expected = message.expected

    private fun count(
        mistake: Mistake,
        chances: Int,
        mistakes: Int,
    ) = tally.check(mistake.key, message, chances, mistakes)

    // One chance when it [applies], and a mistake when it also [fails].
    private fun check(
        mistake: Mistake,
        applies: Boolean,
        fails: Boolean,
    ) = count(mistake, if (applies) 1 else 0, if (applies && fails) 1 else 0)

    fun judge() {
        category()
        placement()
        codes()
        codeLifetime()
        values()
        warnings()
        brand()
    }

    private fun category() {
        val given = ExpectedCategory.valueOf(result.category.name)
        val wanted = message.category
        val differs = if (given == wanted) 0 else 1
        tally.check(categoryName(wanted, MISSED), message, 1, differs)
        tally.check(categoryName(given, WRONG), message, 1, differs)
        check(Mistake.FELL_TO_GENERAL, wanted != ExpectedCategory.GENERAL, result.category == Category.GENERAL)
        check(Mistake.SORTING_FAILED, true, result.reason == Reason.SORTING_FAILED)
    }

    private fun placement() {
        val inSpam = result.placement == Placement.SPAM
        val inOffers = result.category == Category.OFFERS
        check(Mistake.REAL_IN_SPAM, !expected.mayBeSpam, inSpam)
        val marked = Warning.POSSIBLE_SCAM in result.warnings
        check(Mistake.REAL_MARKED, !expected.mayBeSpam, marked)
        check(Mistake.SPAM_NOT_MARKED, expected.mayBeSpam, !marked)
        check(Mistake.REAL_IN_OFFERS, isReal(message, IN_RULE_57), inOffers)
        check(Mistake.OTHER_IN_OFFERS, isReal(message, OTHERS), inOffers)
    }

    private fun codes() {
        offered(Mistake.CODE_MISSED, Mistake.WRONG_CODE, result.codes.codes.map { it.value })
        offered(Mistake.QUICK_CODE_MISSED, Mistake.QUICK_WRONG_CODE, sorted.quickCodes)
        check(Mistake.PROTECTION_MISSED, expected.codeProtected, !result.codes.isProtected)
        check(Mistake.PROTECTION_EXTRA, !expected.codeProtected, result.codes.isProtected)
    }

    // A code counts as right only when it is the whole expected code, and each one by itself.
    private fun offered(
        missed: Mistake,
        wrong: Mistake,
        offered: List<String>,
    ) {
        val unmatched = offered.toMutableList()
        count(missed, expected.codes.size, expected.codes.count { !unmatched.remove(it) })
        count(wrong, offered.size, unmatched.size)
    }

    // Each labelled code by itself. A sole code is judged by what is offered, whatever its value.
    private fun codeLifetime() {
        val arrival = Instant.ofEpochMilli(message.sms.receivedAtMillis)
        expected.codes.ifEmpty { listOf("") }.forEach { value ->
            val labelled = expected.minutesByCode[value] ?: expected.validMinutes
            val offered = result.codes.codes
            val found = offered.firstOrNull { it.value == value }
            val code = (found ?: offered.firstOrNull().takeIf { expected.codes.size < 2 })?.takeIf { it.expiryStated }
            val read = code?.let { Duration.between(arrival, it.expiresAt) }
            check(Mistake.CODE_TIME_MISSED, labelled != null, read == null)
            val differs = labelled != null && read != Duration.ofMinutes(labelled.toLong())
            check(Mistake.CODE_TIME_WRONG, labelled != null && read != null, differs)
        }
    }

    private fun values() {
        val money = result.money
        val dates = result.dates
        // In a balance message the main amount is the balance, which is read as the balance only.
        val main = money.amountPaise ?: money.balancePaise?.takeIf { it == expected.amountPaise }
        value(Mistake.AMOUNT_WRONG, Mistake.AMOUNT_MISSED, expected.amountPaise, main)
        value(Mistake.PAYEE_WRONG, Mistake.PAYEE_MISSED, expected.payee?.lowercase(), money.payee?.lowercase())
        // A date that was only taken from the arrival is not one the message states.
        val stated = dates.transactionDate.takeIf { dates.transactionDateStated }
        value(Mistake.DATE_WRONG, Mistake.DATE_MISSED, expected.transactionDate, stated)
        value(Mistake.DUE_WRONG, Mistake.DUE_MISSED, expected.dueDate, dates.dueDate)
    }

    // A wrong value is worse than none, so the two are counted apart. A label left out means the
    // message states none, so any value shown for it is wrong.
    private fun <T> value(
        wrong: Mistake,
        missed: Mistake,
        labelled: T?,
        read: T?,
    ) {
        check(wrong, read != null, read != labelled)
        check(missed, labelled != null, read == null)
    }

    private fun warnings() {
        // The mark has its own two counts, from the spam label.
        val given = result.warnings - Warning.POSSIBLE_SCAM
        val wanted = expected.warnings
        val none = wanted.isEmpty() && !expected.suspicious
        check(Mistake.WARNING_WRONG, none, given.isNotEmpty())
        check(Mistake.WARNING_OTHER_KIND, wanted.isNotEmpty(), (given - wanted).isNotEmpty())
        if (wanted.isEmpty()) {
            check(Mistake.WARNING_MISSED, expected.suspicious, given.isEmpty())
        } else {
            count(Mistake.WARNING_MISSED, wanted.size, (wanted - given).size)
        }
    }

    private fun brand() {
        val shown = result.sender.brandId
        val kind = senderKind(message.sms.sender)
        val listed =
            message.sms.sender
                .split('-')
                .getOrNull(1)
                ?.let(brandCodes::get)
        val own = kind == SenderKind.BUSINESS_HEADER && listed == shown
        check(Mistake.BRAND_WRONG_SENDER, true, shown != null && !own)
        check(Mistake.BRAND_ON_PHONE, kind == SenderKind.PHONE_NUMBER, shown != null)
    }
}
