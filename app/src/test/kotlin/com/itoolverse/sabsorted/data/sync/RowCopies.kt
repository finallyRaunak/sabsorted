package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessagePlace

internal fun MessageRow.withRuleVersion(version: Int) = copy(version, wordRuleIds, rulesSeq, placement)

/** As a row whose sorting found no word rule, though it knew of them all. */
internal fun MessageRow.unmatched(placement: MessagePlace = MessagePlace.INBOX) = copy(0, "", rulesSeq, placement)

/** As a row that another writer has sorted again since. */
internal fun MessageRow.sortedAgain() =
    copy(ruleVersion, wordRuleIds, rulesSeq, placement, (sortedAt ?: 0) + 1, "GOVERNMENT,")

/** As a row written for another message at the same id. */
internal fun MessageRow.ofPrint(print: String) = copy(ruleVersion, wordRuleIds, rulesSeq, placement, exactPrint = print)

@Suppress("LongParameterList") // The columns a test changes.
private fun MessageRow.copy(
    ruleVersion: Int,
    wordRuleIds: String,
    rulesSeq: Long,
    placement: MessagePlace,
    sortedAt: Long? = this.sortedAt,
    tags: String = this.tags,
    exactPrint: String = this.exactPrint,
) = MessageRow(
    rowId,
    kind,
    providerId,
    fingerprint,
    exactPrint,
    recipe,
    chatKey,
    partyMark,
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
    contentPrints,
)
