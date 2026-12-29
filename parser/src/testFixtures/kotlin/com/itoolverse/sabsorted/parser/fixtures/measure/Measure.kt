// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The two runs over a set (RULE-56): through full sorting and the quick check, as the app calls them.

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.brand.BrandDirectory
import com.itoolverse.sabsorted.parser.brand.SenderCode
import com.itoolverse.sabsorted.parser.fixtures.corpus.BrandList
import com.itoolverse.sabsorted.parser.fixtures.corpus.Contact
import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import java.time.Instant
import java.time.ZoneId
import com.itoolverse.sabsorted.parser.brand.Brand as ListedBrand

private val ZONE = ZoneId.of("Asia/Kolkata")

// The made-up sites of the run have no public page to name as the source of a code.
private const val SOURCE = "https://made-up.example"
private const val BUNDLED_CODES = "/com/itoolverse/sabsorted/parser/sender-codes.tsv"

/** What one run made of one message. */
internal class Sorted(
    val message: LabelledSms,
    val result: SortResult,
    val quickCodes: List<String>,
)

/**
 * Sorts [messages] twice: with the made-up banks of [brands] listed as money senders and contacts
 * readable, and with the bundled list only and nothing known of any sender. With [showIds] false
 * no id leaves the measurement, for a set whose ids may not be printed.
 * [writtenAgainst] says whether the rules were written against these messages; left out, that is so
 * for the practice set only.
 */
fun measure(
    messages: List<LabelledSms>,
    brands: BrandList,
    showIds: Boolean = true,
    writtenAgainst: Boolean? = null,
): Measurement {
    val named = named(brands)
    // A still clock, so that a slow machine never changes a count.
    val listed = MessageSorter(directory(brands)) { 0L }
    val bundled = MessageSorter { 0L }
    return measureResults(
        known = messages.map { sortedBy(listed, it, facts(it)) },
        unknown = messages.map { sortedBy(bundled, it, SenderFacts()) },
        knownCodes = named.associateWith { it },
        unknownCodes = bundledCodes(),
        showIds = showIds,
        writtenAgainst = writtenAgainst,
    )
}

/** The bundled sender codes, each with its brand. */
internal fun bundledCodes(): Map<String, String> =
    checkNotNull(MessageSorter::class.java.getResource(BUNDLED_CODES))
        .readText()
        .lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.split('\t') }
        .associate { it[0] to it[1] }

private fun sortedBy(
    sorter: MessageSorter,
    message: LabelledSms,
    facts: SenderFacts,
): Sorted {
    val arrival = Instant.ofEpochMilli(message.sms.receivedAtMillis)
    val incoming = IncomingMessage(message.sms.sender, message.sms.body, arrival, ZONE)
    val result = sorter.sort(incoming, facts)
    val quick = sorter.quickCheck(message.sms.sender, message.sms.body, arrival, ZONE)
    return Sorted(message, result, quick.codes.codes.map { it.value })
}

// A brand with no name is only a sender code, so it is left out.
private fun named(brands: BrandList): List<String> =
    (brands.banks + brands.businesses + brands.government).filter { it.names.isNotEmpty() }.map { it.code }

private fun directory(brands: BrandList): BrandDirectory {
    val named = (brands.banks + brands.businesses + brands.government).filter { it.names.isNotEmpty() }
    val banks = brands.banks.map { it.code }.toSet()
    return BrandDirectory(
        named.map { ListedBrand(it.code, it.names.first(), it.names.drop(1)) },
        named.map { SenderCode(it.code, it.code, Category.MONEY.takeIf { _ -> it.code in banks }, SOURCE) },
    )
}

private fun facts(message: LabelledSms): SenderFacts {
    val saved =
        when (message.contact) {
            Contact.SAVED -> Known.YES
            Contact.NOT_SAVED -> Known.NO
            Contact.UNKNOWN -> Known.UNKNOWN
        }
    val wroteTo = if (message.wroteTo) Known.YES else Known.NO
    return SenderFacts(savedContact = saved, nearContact = saved, wroteTo = wroteTo)
}

/** The counts of results already made. The code maps say which brand each sender code may show. */
@Suppress("LongParameterList") // The two runs, what each may show, and two things only the caller knows.
internal fun measureResults(
    known: List<Sorted>,
    unknown: List<Sorted>,
    knownCodes: Map<String, String>,
    unknownCodes: Map<String, String>,
    showIds: Boolean,
    writtenAgainst: Boolean? = null,
): Measurement {
    val messages = known.map { it.message }
    val set = setOf(messages)
    return Measurement(
        set = set,
        messages = messages,
        known = judge(known, knownCodes),
        unknown = judge(unknown, unknownCodes),
        showIds = showIds,
        writtenAgainst = writtenAgainst ?: messages.any { setName(it) == PRACTICE },
    )
}

// `practice-money-001` belongs to the set `practice`.
private fun setOf(messages: List<LabelledSms>): String {
    if (messages.isEmpty()) return "empty"
    return messages.map(::setName).distinct().singleOrNull() ?: "mixed"
}

private fun setName(message: LabelledSms) = message.id.substringBeforeLast('-').substringBeforeLast('-')
