// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.fake

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.Category

/** A sorted row in the inbox. Keys and prints are made up and only have to differ. */
@Suppress("LongParameterList") // One for each thing a test varies.
fun messageRow(
    providerId: Long,
    rowId: Long = 0,
    kind: MessageKind = MessageKind.SMS,
    chatKey: String = "chat-a",
    senderKey: String? = "sender-a",
    listDateMs: Long = providerId * 1_000,
    fingerprint: String = "print-$providerId",
    wordRuleIds: String = "",
    rulesSeq: Long = 0,
    ruleVersion: Int = 1,
    exactPrint: String = "exact-$providerId",
    placement: MessagePlace = MessagePlace.INBOX,
    category: Category = Category.GENERAL,
    dateMs: Long = listDateMs,
    box: MessageBox = MessageBox.INBOX,
    threadId: Long? = null,
    ruleCategory: Category? = Category.GENERAL,
    keyAssumed: Boolean = false,
    partyMark: Long? = null,
) = MessageRow(
    rowId = rowId,
    kind = kind,
    providerId = providerId,
    fingerprint = fingerprint,
    exactPrint = exactPrint,
    recipe = 1,
    chatKey = chatKey,
    partyMark = partyMark,
    senderKey = senderKey,
    keyAssumed = keyAssumed,
    dateMs = dateMs,
    listDateMs = listDateMs,
    box = box,
    isRead = false,
    simSubId = null,
    threadId = threadId,
    senderKind = null,
    messageType = null,
    senderCheck = null,
    brandId = null,
    ruleCategory = ruleCategory,
    ruleReason = null,
    ruleWarnings = "",
    scamFinding = null,
    codeProtected = false,
    codeAlerted = false,
    wordRuleIds = wordRuleIds,
    rulesSeq = rulesSeq,
    heldSeq = 0,
    ruleVersion = ruleVersion,
    sortedAt = null,
    tags = "",
    category = category,
    reason = null,
    placement = placement,
    warnings = "",
)

@Suppress("LongParameterList") // One for each thing a test varies.
fun note(
    providerId: Long?,
    changeSeq: Long = 1,
    id: Long = 0,
    fingerprint: String = "print-$providerId",
    kind: MessageKind = MessageKind.SMS,
    starredAt: Long? = null,
    binAt: Long? = null,
    exactPrint: String = "exact-$providerId",
) = MessageDecisionRow(
    id = id,
    kind = kind,
    providerId = providerId,
    fingerprint = fingerprint,
    exactPrint = exactPrint,
    recipe = 1,
    dateMs = 1_000,
    starredAt = starredAt,
    binAt = binAt,
    changeSeq = changeSeq,
)
