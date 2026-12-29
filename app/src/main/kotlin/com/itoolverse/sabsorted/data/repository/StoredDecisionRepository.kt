// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.DecisionWriter
import com.itoolverse.sabsorted.data.decisions.wordsOf
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlin.coroutines.cancellation.CancellationException

/**
 * Saves each decision in user.db and then brings derived.db up to it. A decision that is saved is
 * [DecisionOutcome.DONE] even when that second step fails: the next catch-up does it.
 */
@Suppress("TooManyFunctions") // One for each decision a person can make.
class StoredDecisionRepository(
    private val databases: DatabaseAccess,
    private val writer: DecisionWriter,
    private val catchUp: CatchUp,
    private val onWordRuleAdded: () -> Unit,
) : DecisionRepository {
    override suspend fun setStarred(
        message: MessageHandle,
        starred: Boolean,
    ) = act { writer.setStarred(message, starred) }

    override suspend fun moveTo(
        message: MessageHandle,
        category: Category,
        alsoFuture: Boolean,
    ) = act { writer.moveTo(message, category, alsoFuture) }

    override suspend fun setArchived(
        chatKey: String,
        archived: Boolean,
    ) = act { writer.setArchived(chatKey, archived) }

    override suspend fun moveToBin(messages: List<MessageHandle>) = act { writer.moveToBin(messages) }

    override suspend fun takeOutOfBin(messages: List<MessageHandle>) = act { writer.takeOutOfBin(messages) }

    override suspend fun markSpam(chatKey: String) = act { writer.markSpam(chatKey) }

    override suspend fun notSpam(messages: List<MessageHandle>) = act { writer.notSpam(messages) }

    override suspend fun setOnList(
        senderKey: String,
        list: SenderList,
        listed: Boolean,
    ) = act { writer.setOnList(senderKey, list, listed) }

    override suspend fun setGroupMuted(
        chatKey: String,
        muted: Boolean,
    ) = act { writer.setGroupMuted(chatKey, muted) }

    override suspend fun setPinned(
        chatKey: String,
        pinned: Boolean,
    ) = act { writer.setPinned(chatKey, pinned) }

    override suspend fun addWordRule(words: List<String>): Decided {
        val decided = act { writer.addWordRule(words) }
        if (decided.undo != null) onWordRuleAdded()
        return decided
    }

    override suspend fun removeSpamRule(id: Long) = act { writer.removeSpamRule(id) }

    override suspend fun undo(undo: Undo): DecisionOutcome {
        var wordRuleLive = false
        val outcome =
            act {
                wordRuleLive = writer.undo(undo)
                Decided(DecisionOutcome.DONE)
            }.outcome
        if (wordRuleLive) onWordRuleAdded()
        return outcome
    }

    // While user.db cannot be read nothing is said: an empty list would say that there is none.
    override fun spamRules(): Flow<List<SpamRule>> =
        databases.observeUser { it.dao().observeSpamRules() }.filterNotNull().map { rows ->
            rows.map {
                val bySender = it.ruleType == SpamRuleType.SENDER
                val words = if (bySender) emptyList() else wordsOf(it.value)
                SpamRule(it.id, it.value.takeIf { bySender }, words, it.createdAt)
            }
        }

    override fun listed(list: SenderList): Flow<List<String>> =
        databases.observeUser { it.dao().observeList(list) }.filterNotNull()

    // No failure is passed on: its message could quote what was being written.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun act(write: suspend () -> Decided): Decided {
        val decided =
            try {
                write()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                return Decided(DecisionOutcome.UNAVAILABLE)
            }
        if (decided.outcome == DecisionOutcome.DONE) {
            try {
                catchUp.run()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                // Saved. The next catch-up applies it.
            }
        }
        return decided
    }
}
