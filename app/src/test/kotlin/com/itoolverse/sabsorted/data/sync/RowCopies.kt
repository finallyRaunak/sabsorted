// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessagePlace

internal fun MessageRow.withRuleVersion(version: Int) = copy(version, wordRuleIds, rulesSeq, placement)

/** As a row in the inbox whose sorting found no word rule, though it knew of them all. */
internal fun MessageRow.unmatched() = copy(0, "", rulesSeq, MessagePlace.INBOX)

private fun MessageRow.copy(
    ruleVersion: Int,
    wordRuleIds: String,
    rulesSeq: Long,
    placement: MessagePlace,
) = MessageRow(
    rowId,
    kind,
    providerId,
    fingerprint,
    exactPrint,
    recipe,
    chatKey,
    senderKey,
    keyAssumed,
    dateMs,
    listDateMs,
    box,
    isRead,
    simSubId,
    threadId,
    senderKind,
    messageType,
    senderCheck,
    brandId,
    ruleCategory,
    ruleReason,
    ruleWarnings,
    scamFinding,
    codeProtected,
    codeAlerted,
    wordRuleIds,
    rulesSeq,
    heldSeq,
    ruleVersion,
    sortedAt,
    tags,
    category,
    reason,
    placement,
    warnings,
)
