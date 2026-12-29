// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Counts where sorting differs from the labels (RULE-56). Keeps ids and numbers only.

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.brand.BrandDirectory
import com.itoolverse.sabsorted.parser.brand.SenderCode
import com.itoolverse.sabsorted.parser.fixtures.corpus.BrandList
import com.itoolverse.sabsorted.parser.fixtures.corpus.Contact
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.SenderKind
import com.itoolverse.sabsorted.parser.fixtures.corpus.senderKind
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import com.itoolverse.sabsorted.parser.brand.Brand as ListedBrand

private val ZONE = ZoneId.of("Asia/Kolkata")

// The made-up sites of the run have no public page to name as the source of a code.
private const val SOURCE = "https://made-up.example"

/** Sorts [messages] as the app does, with the made-up banks of [brands] listed as money senders. */
fun measure(
    messages: List<LabelledSms>,
    brands: BrandList,
): Measurement {
    // A still clock, so that a slow machine never changes a count.
    val sorter = MessageSorter(directory(brands)) { 0L }
    return measureResults(messages.map { it to sorter.sort(incoming(it), facts(it)) })
}

// A brand with no name is only a sender code, so it is left out.
private fun directory(brands: BrandList): BrandDirectory {
    val named = (brands.banks + brands.businesses + brands.government).filter { it.names.isNotEmpty() }
    val banks = brands.banks.map { it.code }.toSet()
    return BrandDirectory(
        named.map { ListedBrand(it.code, it.names.first(), it.names.drop(1)) },
        named.map { SenderCode(it.code, it.code, Category.MONEY.takeIf { _ -> it.code in banks }, SOURCE) },
    )
}

private fun incoming(message: LabelledSms) =
    IncomingMessage(
        message.sms.sender,
        message.sms.body,
        Instant.ofEpochMilli(message.sms.receivedAtMillis),
        ZONE,
    )

private fun facts(message: LabelledSms): SenderFacts {
    val saved =
        when (message.contact) {
            Contact.SAVED -> Known.YES
            Contact.NOT_SAVED -> Known.NO
            Contact.UNKNOWN -> Known.UNKNOWN
        }
    return SenderFacts(savedContact = saved, wroteTo = if (message.wroteTo) Known.YES else Known.NO)
}

internal fun measureResults(results: List<Pair<LabelledSms, SortResult>>): Measurement {
    val tally = Tally()
    results.forEach { (message, result) -> Judged(message, result, tally).judge() }
    return Measurement(setOf(results.map { it.first }), results.map { it.first }, offered(results), tally.ids)
}

// `practice-money-001` belongs to the set `practice`.
private fun setOf(messages: List<LabelledSms>): String =
    messages
        .map { it.id.substringBeforeLast('-').substringBeforeLast('-') }
        .distinct()
        .singleOrNull() ?: "mixed"

private fun offered(results: List<Pair<LabelledSms, SortResult>>): Map<String, Int> =
    (listOf(ALL) + LANGUAGES.map(::key)).associateWith { language ->
        results.filter { language == ALL || key(it.first.language) == language }.sumOf { it.second.codes.codes.size }
    }

private class Tally {
    val ids = mutableMapOf<String, MutableList<String>>()

    fun add(
        name: String,
        message: LabelledSms,
    ) {
        val languages = listOfNotNull(ALL, key(message.language).takeIf { message.language in LANGUAGES })
        languages.forEach { ids.getOrPut("$name.$it") { mutableListOf() }.add(message.id) }
    }
}

private class Judged(
    private val message: LabelledSms,
    private val result: SortResult,
    private val tally: Tally,
) {
    private val expected = message.expected

    private fun count(
        mistake: Mistake,
        times: Int = 1,
    ) = repeat(times) { tally.add(mistake.key, message) }

    private fun countIf(
        mistake: Mistake,
        holds: Boolean,
    ) = count(mistake, if (holds) 1 else 0)

    fun judge() {
        category()
        placement()
        codes()
        values()
        warnings()
        brand()
    }

    private fun category() {
        val given = result.category.name
        val wanted = message.category.name
        if (given != wanted) {
            tally.add(categoryName(ExpectedCategory.valueOf(given), WRONG), message)
            tally.add(categoryName(message.category, MISSED), message)
        }
        countIf(
            Mistake.FELL_TO_GENERAL,
            result.category == Category.GENERAL && message.category != ExpectedCategory.GENERAL,
        )
        countIf(Mistake.SORTING_FAILED, result.reason == Reason.SORTING_FAILED)
    }

    private fun placement() {
        countIf(Mistake.REAL_IN_SPAM, !expected.mayBeSpam && result.placement == Placement.SPAM)
        countIf(Mistake.SPAM_MISSED, expected.mayBeSpam && result.placement != Placement.SPAM)
        countIf(Mistake.REAL_IN_OFFERS, isRealNotOffer(message) && result.category == Category.OFFERS)
    }

    private fun codes() {
        val offered = result.codes.codes.map { it.value }
        val notOffered = offered.toMutableList()
        count(Mistake.CODE_MISSED, expected.codes.count { !notOffered.remove(it) })
        count(Mistake.WRONG_CODE, notOffered.size)

        val labelled = expected.validMinutes ?: return
        val code =
            result.codes.codes
                .firstOrNull()
                ?.takeIf { it.expiryStated }
        val read = code?.let { Duration.between(Instant.ofEpochMilli(message.sms.receivedAtMillis), it.expiresAt) }
        countIf(Mistake.CODE_TIME_MISSED, read == null)
        countIf(Mistake.CODE_TIME_WRONG, read != null && read != Duration.ofMinutes(labelled.toLong()))
    }

    private fun values() {
        val money = result.money
        val dates = result.dates
        value(Mistake.AMOUNT_WRONG, Mistake.AMOUNT_MISSED, expected.amountPaise, money.amountPaise)
        value(Mistake.PAYEE_WRONG, Mistake.PAYEE_MISSED, expected.payee?.lowercase(), money.payee?.lowercase())
        // A date that was only taken from the arrival is not one the message states.
        val stated = dates.transactionDate.takeIf { dates.transactionDateStated }
        value(Mistake.DATE_WRONG, Mistake.DATE_MISSED, expected.transactionDate, stated)
        value(Mistake.DUE_WRONG, Mistake.DUE_MISSED, expected.dueDate, dates.dueDate)
    }

    // A wrong value is worse than none, so the two are counted apart.
    private fun <T> value(
        wrong: Mistake,
        missed: Mistake,
        labelled: T?,
        read: T?,
    ) {
        countIf(wrong, read != null && read != labelled)
        countIf(missed, read == null && labelled != null)
    }

    private fun warnings() {
        val wanted = expected.warnings
        if (wanted.isEmpty() && expected.suspicious) {
            countIf(Mistake.WARNING_MISSED, result.warnings.isEmpty())
        } else {
            count(Mistake.WARNING_WRONG, (result.warnings - wanted).size)
            count(Mistake.WARNING_MISSED, (wanted - result.warnings).size)
        }
    }

    private fun brand() {
        val shown = result.sender.brandId ?: return
        val kind = senderKind(message.sms.sender)
        val own =
            kind == SenderKind.BUSINESS_HEADER && message.sms.sender
                .split('-')
                .getOrNull(1) == shown
        countIf(Mistake.BRAND_WRONG_SENDER, !own)
        countIf(Mistake.BRAND_ON_PHONE, kind == SenderKind.PHONE_NUMBER)
    }
}
