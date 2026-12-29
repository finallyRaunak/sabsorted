// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The decisions a command makes, through the repository a screen uses.

package com.itoolverse.sabsorted.lab.data

import android.content.Context
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.repository.Decided
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.DecisionRepository
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

private const val PAGE = 500

private fun MessageRow.handle() = MessageHandle(MessageRef(kind, providerId), exactPrint)

internal suspend fun everyRow(data: DataEntryPoint): List<MessageRow> {
    val rows = mutableListOf<MessageRow>()
    do {
        val page = checkNotNull(data.databases().derived { it.dao().allRows(rows.lastOrNull()?.rowId ?: 0, PAGE) })
        rows += page
    } while (page.size == PAGE)
    return rows
}

private suspend fun DecisionRepository.make(
    choice: Choice,
    row: MessageRow,
): Decided {
    val handle = row.handle()
    val sender = checkNotNull(row.senderKey)
    val other = if (row.ruleCategory == Category.OFFERS) Category.MONEY else Category.OFFERS
    return when (choice) {
        Choice.STAR -> setStarred(handle, true)
        Choice.CORRECT_ONE -> moveTo(handle, other, alsoFuture = false)
        Choice.CORRECT_SENDER -> moveTo(handle, other, alsoFuture = true)
        Choice.BLOCK -> setOnList(sender, SenderList.BLOCKED, true)
        Choice.TRUST -> setOnList(sender, SenderList.TRUSTED, true)
        Choice.MUTE_SENDER -> setOnList(sender, SenderList.MUTED, true)
        Choice.ARCHIVE -> setArchived(row.chatKey, true)
        Choice.BIN -> moveToBin(listOf(handle))
        Choice.SPAM_CHAT -> markSpam(row.chatKey)
        Choice.NOT_SPAM -> notSpam(listOf(handle))
        Choice.PIN -> setPinned(row.chatKey, true)
    }
}

/** One of every kind of decision. The answer names the messages by id and counts what was not done. */
internal suspend fun decide(
    data: DataEntryPoint,
    seed: Long,
): Map<String, Any> {
    val chosen = choose(everyRow(data), seed)
    val decisions = data.decisions()
    var failed = 0
    var done = 0

    suspend fun act(decided: suspend () -> Decided) {
        if (decided().outcome == DecisionOutcome.DONE) done++ else failed++
    }
    chosen.picks.forEach { (choice, row) -> act { decisions.make(choice, row) } }
    chosen.muted?.let { act { decisions.setGroupMuted(it.chatKey, true) } }
    act { decisions.addWordRule(listOf(RULE_WORD)) }
    // The word rule is tried on the rows by a rebuild.
    data.rebuild().run()
    return mapOf(
        "seed" to seed,
        "done" to done,
        "failed" to failed,
        "missing" to (Choice.entries.size - chosen.picks.size) + if (chosen.muted == null) 1 else 0,
        "mutedIsGroup" to chosen.isGroup,
        "chosen" to chosen.refs.map { (choice, ref) -> choice.name + " " + ref.short() },
    )
}

/**
 * One act on the large chat: marks it as spam or takes the mark back, or blocks its sender or unblocks.
 * [count] is how many of its messages an act takes back at most.
 */
internal suspend fun actOnBigChat(
    context: Context,
    data: DataEntryPoint,
    kind: String,
    count: Int,
): Map<String, Any> {
    val big = phoneSender(BIG_CHAT_NUMBER)
    val rows = everyRow(data).filter { it.senderKey?.endsWith(big) == true }
    check(rows.isNotEmpty())
    val key = checkNotNull(rows.first().senderKey)
    val eligible = rows.filter { it.box.isIncoming && !it.codeProtected }
    val before = stateOf(data)
    val decisions = data.decisions()
    var outcome: DecisionOutcome? = null
    var on = false
    watched(context, data) {
        outcome =
            if (kind == "block") {
                on = before["bigBlocked"] == 0L
                decisions.setOnList(key, SenderList.BLOCKED, on).outcome
            } else if (before["bigMarked"] == 0L) {
                on = true
                decisions.markSpam(rows.first().chatKey).outcome
            } else {
                decisions.notSpam(eligible.take(count).map { it.handle() }).outcome
            }
    }
    return mapOf(
        "chat" to rows.size,
        "eligible" to eligible.size,
        "on" to on,
        "done" to (outcome == DecisionOutcome.DONE),
    )
}
