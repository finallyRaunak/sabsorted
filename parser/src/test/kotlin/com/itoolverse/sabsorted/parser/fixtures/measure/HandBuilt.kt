// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.CodeResult
import com.itoolverse.sabsorted.parser.DateDetails
import com.itoolverse.sabsorted.parser.FoundCode
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.parser.MoneyDetails
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.RuleOutcome
import com.itoolverse.sabsorted.parser.SenderDetails
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.corpus.Brand
import com.itoolverse.sabsorted.parser.fixtures.corpus.BrandList
import com.itoolverse.sabsorted.parser.fixtures.corpus.Expected
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.Language
import com.itoolverse.sabsorted.parser.fixtures.corpus.family
import com.itoolverse.sabsorted.parser.fixtures.corpus.numbered
import java.time.Instant
import java.time.LocalDate
import com.itoolverse.sabsorted.parser.SenderKind as ReadKind

internal val BANKS = BrandList(banks = listOf(Brand("DMQUIL", listOf("Quillstone Bank"))))
internal val BANK = businessSender("DMQUIL", SenderType.TRANSACTIONAL)

@Suppress("LongParameterList") // One value for each label a test may set.
internal fun labelled(
    number: Int = 1,
    category: ExpectedCategory = ExpectedCategory.GENERAL,
    expected: Expected = Expected(),
    language: Language = Language.ENGLISH,
    sender: String = BANK,
    set: String = "practice",
): LabelledSms {
    val drafts = family("hand", language, sender) { message(number, category, "Made-up body $number.", expected) }
    return numbered(set, drafts).single()
}

@Suppress("LongParameterList") // One value for each thing that is counted.
internal fun result(
    message: LabelledSms,
    category: Category = Category.GENERAL,
    placement: Placement = Placement.INBOX,
    codes: List<String> = emptyList(),
    minutes: Long? = null,
    seconds: Long? = minutes?.let { it * 60 },
    amountPaise: Long? = null,
    payee: String? = null,
    transactionDate: LocalDate? = null,
    dateStated: Boolean = transactionDate != null,
    dueDate: LocalDate? = null,
    warnings: Set<Warning> = emptySet(),
    brandId: String? = null,
    reason: Reason = Reason.NOTHING_MATCHED,
    quickCodes: List<String> = codes,
    isProtected: Boolean = codes.isNotEmpty(),
): Sorted {
    val arrival = Instant.ofEpochMilli(message.sms.receivedAtMillis)
    val found =
        codes.map { FoundCode(it, null, arrival.plusSeconds(seconds ?: 86_400), seconds != null) }
    val full =
        SortResult(
            category = category,
            reason = reason,
            evidence =
                com.itoolverse.sabsorted.parser
                    .Evidence(),
            placement = placement,
            tags = emptyList(),
            warnings = warnings,
            codes = CodeResult(found, isProtected, null),
            money = MoneyDetails(amountPaise, null, payee, null, null, null),
            dates = DateDetails(transactionDate, dateStated, dueDate, null),
            sender = SenderDetails(ReadKind.UNKNOWN, MessageType.NONE, null, brandId, null),
            byRules = RuleOutcome(category, reason),
            possibleScam = null,
            ruleVersion = 1,
        )
    return Sorted(message, full, quickCodes)
}

internal val LISTED_CODES = mapOf("DMQUIL" to "DMQUIL")

internal fun counted(
    vararg known: Sorted,
    unknown: List<Sorted> = known.toList(),
    showIds: Boolean = true,
    writtenAgainst: Boolean? = null,
) = measureResults(known.toList(), unknown, LISTED_CODES, LISTED_CODES, showIds, writtenAgainst)
