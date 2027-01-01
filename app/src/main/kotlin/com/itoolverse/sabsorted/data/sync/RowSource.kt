// The row that is written for one message: what sorting said, its keys, and the person's decisions applied.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.decisions.placeRewritten
import com.itoolverse.sabsorted.data.decisions.warningsText
import com.itoolverse.sabsorted.data.decisions.wordRuleIds
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.Likeness
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.SenderKey
import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.model.partyMarkOf
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Reason

/** What the row is built from, besides the message. */
@Suppress("LongParameterList") // One for each thing a row is built from.
internal class RowSource(
    val facts: SortedFacts,
    /** The row at this id now, whosever it is. */
    val old: MessageRow?,
    /** Rows were marked stale since the message was taken up: what was found may be old already. */
    val markedStale: Boolean,
    val note: MessageDecisionRow?,
    val country: String?,
    /** How [old] stands to a message of another print that has a part unread. */
    val likeness: Likeness = Likeness.OTHER,
    /** Every part that could be read for [old] can be read now: the message is a print of it. */
    val isAllStillRead: Boolean = false,
    val mayRing: Boolean = false,
    /** Put in the store by a restore or an import, so that it never rings. */
    val isAdded: Boolean = false,
) {
    /**
     * What [old] holds against hiding goes on: a protected code, what holds it back from sender and word rules,
     * and its place in the list. Also where nothing tells, as none of these can silence or hide a message.
     */
    val isOfOld = likeness != Likeness.OTHER

    /**
     * An alert is taken as given only when nothing that was read then is unreadable now, as that could hold
     * another code: a second alert is better than none.
     */
    val isAlerted
        get() =
            // Only a code that may not have sounded yet is left to ring. A row that is there keeps what it had.
            isAdded ||
                (!mayRing && old?.exactPrint != facts.exactPrint) ||
                (old?.codeAlerted == true && (old.exactPrint == facts.exactPrint || isAllStillRead))
}

internal fun rowFor(
    message: StoredMessage,
    source: RowSource,
    keys: KeyMaker,
    decisions: DecisionSnapshot,
): MessageRow {
    val facts = source.facts
    // The row of this very message, sorted before.
    val before =
        source.old?.takeIf { (source.isOfOld || it.exactPrint == facts.exactPrint) && it.ruleCategory != null }
    val senderKey = if (message.box.isIncoming) keys.senderKey(message.sender, source.country) else null
    val unplaced =
        unplaced(
            message,
            source,
            keys.chatKey(message, source.country),
            senderKey,
            keptWordRules(facts, before, decisions),
        )
    val placed = placeRewritten(unplaced, before?.heldSeq ?: 0, source.note, decisions)
    return unplaced.placed(
        placed.effect.category,
        placed.effect.reason,
        placed.effect.placement,
        warningsText(placed.effect.warnings),
        placed.heldSeq,
    )
}

// RULE-51: a rule that did not catch a sorted message before does not catch it now, unless it is newer than
// that sorting or the message is in Spam already.
private fun keptWordRules(
    facts: SortedFacts,
    before: MessageRow?,
    decisions: DecisionSnapshot,
): String {
    if (before == null || before.placement == MessagePlace.SPAM) return facts.wordRuleIds
    val had = wordRuleIds(before).toSet()
    return facts.wordRuleIds
        .split(',')
        .mapNotNull(String::toLongOrNull)
        .filter { id -> id in had || (decisions.wordRule(id)?.changeSeq ?: 0) > before.rulesSeq }
        .joinToString("") { "$it," }
}

private fun unplaced(
    message: StoredMessage,
    source: RowSource,
    chatKey: String,
    senderKey: SenderKey?,
    wordRuleIds: String,
): MessageRow {
    val facts = source.facts
    val same = source.old?.takeIf { source.isOfOld || it.exactPrint == facts.exactPrint }
    return MessageRow(
        rowId = source.old?.rowId ?: 0,
        kind = message.ref.kind,
        providerId = message.ref.id,
        fingerprint = facts.fingerprint,
        exactPrint = facts.exactPrint,
        recipe = PRINT_RECIPE,
        chatKey = chatKey,
        partyMark = partyMarkOf(message.parties),
        senderKey = senderKey?.value,
        keyAssumed = senderKey?.assumed == true,
        dateMs = message.dateMs,
        listDateMs = listDateFor(message, same),
        box = message.box,
        isRead = message.isRead,
        simSubId = message.subId,
        threadId = message.threadId,
        senderKind = facts.senderKind,
        messageType = facts.messageType,
        senderCheck = facts.senderCheck,
        brandId = facts.brandId,
        ruleCategory = facts.ruleCategory,
        ruleReason = facts.ruleReason,
        ruleWarnings = facts.ruleWarnings,
        scamFinding = facts.scamFinding,
        // RULE-63: once protected as a code, always.
        codeProtected = facts.codeProtected || same?.codeProtected == true,
        codeAlerted = source.isAlerted,
        wordRuleIds = wordRuleIds,
        rulesSeq = facts.rulesSeq,
        heldSeq = 0,
        ruleVersion = if (source.markedStale) 0 else facts.ruleVersion,
        sortedAt = facts.sortedAt,
        tags = facts.tags,
        category = facts.ruleCategory,
        reason = facts.ruleReason,
        placement = MessagePlace.INBOX,
        warnings = "",
        contentPrints = facts.contentPrints,
    )
}

// One put back to its arrival, once the clock was seen to be right, stays there.
private fun listDateFor(
    message: StoredMessage,
    same: MessageRow?,
) = if (same?.listDateMs == message.dateMs) message.dateMs else listDateOf(message.dateMs, message.dateSentMs)

private fun MessageRow.placed(
    category: Category?,
    reason: Reason?,
    placement: MessagePlace,
    warnings: String,
    heldSeq: Long,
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
