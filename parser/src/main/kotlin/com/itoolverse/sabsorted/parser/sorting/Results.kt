// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Puts the two decisions and what was read into one result (RULE-2).

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.CodeResult
import com.itoolverse.sabsorted.parser.DateDetails
import com.itoolverse.sabsorted.parser.MoneyDetails
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.RuleOutcome
import com.itoolverse.sabsorted.parser.SenderDetails
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.Tag
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.brand.BrandMatch
import com.itoolverse.sabsorted.parser.money.readDates
import com.itoolverse.sabsorted.parser.money.readMoney
import com.itoolverse.sabsorted.parser.sender.SenderName
import com.itoolverse.sabsorted.parser.sender.senderCheck
import java.time.LocalDate

internal fun senderDetails(
    sender: SenderName,
    brand: BrandMatch?,
    mismatch: Boolean,
) = SenderDetails(sender.kind, sender.type, senderCheck(sender.kind, mismatch), brand?.brand?.id, brand?.brand?.name)

/** The two decisions of RULE-15, what the rules alone say, and what a pattern marks. */
internal class Decided(
    val byRules: CategoryDecision,
    val shown: CategoryDecision,
    val placement: PlacementDecision,
    val possibleScam: SpamFinding?,
)

internal fun fullResult(
    found: Findings,
    decided: Decided,
    warnings: Set<Warning>,
    // From the day of arrival to the latest day that can be today.
    days: ClosedRange<LocalDate>,
    limit: TimeLimit,
): SortResult {
    val shown = decided.shown
    val placement = decided.placement
    val money = limit.step { readMoney(found.text, found.movement, found.billRead) }
    val dates =
        limit.last {
            val delivered = found.delivery != null
            readDates(found.text, found.dates, found.movement, found.bill, delivered, days.start, days.endInclusive)
        }
    return SortResult(
        category = shown.category,
        reason = placement.reason ?: shown.reason,
        evidence = if (placement.reason == null) shown.evidence else placement.evidence,
        placement = placement.placement,
        tags = tagsFor(found, shown.category),
        warnings = warnings,
        codes = found.codes,
        money = money,
        dates = dates,
        sender = senderDetails(found.sender, found.brand, Warning.SENDER_MISMATCH in warnings),
        byRules = RuleOutcome(decided.byRules.category, decided.byRules.reason),
        possibleScam = decided.possibleScam,
        ruleVersion = RULE_VERSION,
    )
}

/** A message the finders did not finish: only the code, the sender and the person's decisions are known. */
internal fun failedResult(
    sender: SenderName,
    codes: CodeResult,
    shown: CategoryDecision,
    placement: PlacementDecision,
) = SortResult(
    category = shown.category,
    reason = placement.reason ?: shown.reason,
    evidence = placement.evidence,
    placement = placement.placement,
    tags = listOfNotNull(Tag.CODE.takeIf { codes.codes.isNotEmpty() }),
    warnings = emptySet(),
    codes = codes,
    money = MoneyDetails(null, null, null, null, null, null),
    dates = DateDetails(null, false, null, null),
    sender = senderDetails(sender, brand = null, mismatch = false),
    byRules = RuleOutcome(SORTING_FAILED.category, SORTING_FAILED.reason),
    possibleScam = null,
    ruleVersion = RULE_VERSION,
)
