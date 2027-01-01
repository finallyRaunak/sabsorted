package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.decisions.ActUndo
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.DecisionWriter
import com.itoolverse.sabsorted.data.decisions.shown
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlin.coroutines.cancellation.CancellationException

/**
 * Saves each decision in user.db and then brings derived.db up to it. A decision that is saved is
 * [DecisionOutcome.DONE] even when that second step fails: the next catch-up does it. A decision that changes who
 * is heard is saved inside [hook], and one it refuses is [DecisionOutcome.UNAVAILABLE].
 */
@Suppress("TooManyFunctions") // One for each decision a person can make.
class StoredDecisionRepository(
    private val databases: DatabaseAccess,
    private val writer: DecisionWriter,
    private val catchUp: CatchUp,
    private val hook: DecisionHook,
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

    override suspend fun markSpam(chatKey: String) = act(DecisionChange.MarkedSpam) { writer.markSpam(chatKey) }

    override suspend fun notSpam(messages: List<MessageHandle>) =
        act(DecisionChange.NotSpam) { writer.notSpam(messages) }

    override suspend fun setOnList(
        senderKey: String,
        list: SenderList,
        listed: Boolean,
    ) = act(DecisionChange.OnList(senderKey, list, listed)) { writer.setOnList(senderKey, list, listed) }

    override suspend fun setGroupMuted(
        chatKey: String,
        muted: Boolean,
    ) = act(DecisionChange.GroupMuted(chatKey, muted)) { writer.setGroupMuted(chatKey, muted) }

    override suspend fun setPinned(
        chatKey: String,
        pinned: Boolean,
    ) = act { writer.setPinned(chatKey, pinned) }

    override suspend fun addWordRule(words: List<String>): Decided {
        val decided = act { writer.addWordRule(words) }
        if (decided.undo != null) onWordRuleAdded()
        return decided
    }

    override suspend fun removeSpamRule(rule: SpamRule) =
        act(DecisionChange.SpamRuleRemoved(rule.senderKey)) { writer.removeSpamRule(rule) }

    override suspend fun undo(undo: Undo): DecisionOutcome {
        var wordRuleLive = false
        val outcome =
            act(DecisionChange.Undone) {
                wordRuleLive = writer.undo(undo)
                Decided(DecisionOutcome.DONE)
            }.outcome
        if (wordRuleLive) onWordRuleAdded()
        val isGone = outcome == DecisionOutcome.DONE && (undo as ActUndo).metGone
        return if (isGone) DecisionOutcome.MESSAGE_CHANGED else outcome
    }

    override fun spamRules(): Flow<List<SpamRule>?> =
        databases.observeUser { it.dao().observeSpamRules() }.map { rows -> rows?.map { it.shown() } }

    override fun listed(list: SenderList): Flow<List<String>?> = databases.observeUser { it.dao().observeList(list) }

    // No failure is passed on: its message could quote what was being written.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun act(
        change: DecisionChange? = null,
        write: suspend () -> Decided,
    ): Decided {
        // Kept as soon as it is made: what the hook does after it cannot unsave it.
        var written: Decided? = null
        val save: suspend () -> Boolean = { write().also { written = it }.outcome == DecisionOutcome.DONE }
        val decided =
            try {
                if (change == null) save() else hook.around(change, save)
                written
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                written
            } ?: return Decided(DecisionOutcome.UNAVAILABLE)
        // With an Undo something was saved, also when not all that was asked for could be.
        if (decided.outcome == DecisionOutcome.DONE || decided.undo != null) {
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
