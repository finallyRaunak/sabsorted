// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isGroupChat
import com.itoolverse.sabsorted.data.repository.Decided
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.repository.Undo
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.RuleTrial
import com.itoolverse.sabsorted.parser.WordSpamRule
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

private const val WORD_SEPARATOR = "\n"
private val LINE_BREAKS = Regex("\\R")

/** A word rule's value as its words. */
internal fun wordsOf(value: String): List<String> = value.split(WORD_SEPARATOR)

/**
 * The only writer of the person's decisions. Each act is one transaction on user.db, under one change number,
 * and touches derived.db not at all. A failure of user.db is thrown, and then nothing was changed.
 */
@Suppress("LongParameterList", "TooManyFunctions") // One function for each decision a person can make.
class DecisionWriter(
    private val user: UserDatabase,
    derived: DerivedDatabase,
    store: MessageStore,
    sims: SimCards,
    formatter: NumberFormatter,
    ownNumbers: suspend () -> OwnNumbers,
    private val clock: PhoneClock,
) {
    private val messages = SeenMessages(user, derived, store, sims, formatter, ownNumbers, clock)

    // The change that last set each thing, so that Undo leaves a later act alone even where it wrote the same.
    private val lastSet = ConcurrentHashMap<String, Long>()

    suspend fun setStarred(
        message: MessageHandle,
        starred: Boolean,
    ): Decided =
        onMessages(messages.shown(listOf(message))) { seen ->
            val now = clock.nowMs()
            seen.forEach { one -> onNote(one, now, STAR) { if (starred) it ?: now else null } }
        }

    suspend fun moveTo(
        message: MessageHandle,
        category: Category,
        alsoFuture: Boolean,
    ): Decided {
        val seen = messages.shown(listOf(message))
        if (alsoFuture && seen?.any { it.senderKey == null } == true) return Decided(DecisionOutcome.NO_SENDER)
        return onMessages(seen) { found ->
            val now = clock.nowMs()
            found.forEach { one -> onNote(one, now, CATEGORY) { category } }
            if (alsoFuture) found.forEach { correct(checkNotNull(it.senderKey), category, now) }
        }
    }

    suspend fun setArchived(
        chatKey: String,
        archived: Boolean,
    ): Decided =
        onMessages(messages.chat(chatKey)) { seen ->
            val now = clock.nowMs()
            seen.forEach { one -> onNote(one, now, ARCHIVED) { if (archived) it ?: now else null } }
        }

    suspend fun moveToBin(handles: List<MessageHandle>): Decided {
        val seen = messages.shown(handles)
        val equal = seen?.let { messages.countEqual(it) }.orEmpty()
        return onMessages(seen) { found ->
            val now = clock.nowMs()
            found.forEach { one ->
                onNote(one, now, BIN) { if (it.binAt != null) it else Bin(now, equal[one.ref], it.keptAt) }
            }
        }
    }

    suspend fun takeOutOfBin(handles: List<MessageHandle>): Decided =
        onMessages(messages.shown(handles)) { seen ->
            val now = clock.nowMs()
            seen.forEach { one -> onNote(one, now, BIN) { if (it.binAt == null) it else Bin(null, null, now) } }
        }

    suspend fun markSpam(chatKey: String): Decided =
        onMessages(messages.chat(chatKey)) { seen ->
            val now = clock.nowMs()
            seen.filter { it.incoming && !it.codeProtected }.forEach { one ->
                onNote(one, now, SPAM) {
                    val notSpamAt = it.notSpamAt
                    val stands = it.markedAt != null && (notSpamAt == null || it.markedAt > notSpamAt)
                    // The later choice wins, also when the clock stands or has gone back.
                    if (stands) it else it.copy(markedAt = maxOf(now, (notSpamAt ?: 0) + 1))
                }
            }
            if (!isGroupChat(chatKey)) {
                seen.mapNotNull { it.peerKey }.distinct().forEach {
                    enliven(
                        SpamSlot(SpamRuleType.SENDER, it, now),
                        now,
                    )
                }
            }
        }

    suspend fun notSpam(handles: List<MessageHandle>): Decided =
        onMessages(messages.shown(handles)) { seen -> seen.forEach { notSpam(it) } }

    suspend fun setOnList(
        senderKey: String,
        list: SenderList,
        listed: Boolean,
    ): Decided {
        if (senderKey.isBlank()) return Decided(DecisionOutcome.NO_SENDER)
        return commit {
            val now = clock.nowMs()
            val slot = ListSlot(senderKey, list, now)
            val opposite =
                when (list) {
                    SenderList.BLOCKED -> SenderList.TRUSTED
                    SenderList.TRUSTED -> SenderList.BLOCKED
                    SenderList.MUTED, SenderList.NOT_SPAM -> null
                }
            val trust = ListSlot(senderKey, SenderList.TRUSTED, now)
            val wasTrusted = trust.read(dao).isLive
            together {
                if (!listed) {
                    remove(slot, now)
                } else {
                    enliven(slot, now)
                    opposite?.let { remove(ListSlot(senderKey, it, now), now) }
                }
            }
            if (wasTrusted && !trust.read(dao).isLive) countAgain(senderKey)
        }
    }

    suspend fun setGroupMuted(
        chatKey: String,
        muted: Boolean,
    ): Decided = setChat(ChatSlot(chatKey, ChatMark.MUTED), muted)

    suspend fun setPinned(
        chatKey: String,
        pinned: Boolean,
    ): Decided = setChat(ChatSlot(chatKey, ChatMark.PINNED), pinned)

    /** Words the parser cannot read are left out; with none left, nothing is changed. */
    suspend fun addWordRule(words: List<String>): Decided {
        val readable = words.map { it.replace(LINE_BREAKS, " ").trim() }.filter(::isReadable).distinct()
        if (readable.isEmpty()) return Decided(DecisionOutcome.DONE)
        val value = readable.joinToString(WORD_SEPARATOR)
        return commit {
            val now = clock.nowMs()
            enliven(SpamSlot(SpamRuleType.WORDS, value, now), now)
        }
    }

    suspend fun removeSpamRule(id: Long): Decided =
        commit {
            val rule = dao.spamRules().firstOrNull { it.id == id }
            val now = clock.nowMs()
            if (rule != null) remove(SpamSlot(rule.ruleType, rule.value, now), now)
        }

    /** Returns true when a word rule came into force, which sorting has to hear of. */
    suspend fun undo(undo: Undo): Boolean {
        val act = undo as ActUndo
        var wordRuleLive = false
        commit {
            act.steps.asReversed().forEach { group ->
                val untouched = group.all { lastSet[it.slot.key] == act.seq && it.holds(dao) }
                if (untouched) {
                    group.forEach { step ->
                        step.revert(this)
                        if (afterRevert(step.slot)) wordRuleLive = true
                    }
                }
            }
        }
        return wordRuleLive
    }

    // Undo of a trust ends it, as removing it does. Returns true for a word rule that is in force again.
    private suspend fun Change.afterRevert(slot: Slot<*>): Boolean {
        if (slot is ListSlot && slot.list == SenderList.TRUSTED && !slot.read(dao).isLive) countAgain(slot.senderKey)
        return slot is SpamSlot && slot.type == SpamRuleType.WORDS && slot.read(dao).isLive
    }

    /**
     * For a message that has just arrived in the chat: no message of it stays archived (BIN-1). One that is
     * not newer than the chat's archive mark, as [arrivedMs] tells, was only found late and changes nothing.
     * Returns false when the store did not answer, and then the caller tries again.
     */
    suspend fun unarchive(
        chatKey: String,
        arrivedMs: Long = Long.MAX_VALUE,
    ): Boolean {
        val ids = mutableListOf<Long>()
        var archivedAt = 0L
        var complete = true
        var after = 0L
        do {
            val notes = user.dao().archivedNotes(after, PAGE)
            val found = messages.ofChat(notes, chatKey)
            ids += found.ids
            val ofChat = found.ids.toSet()
            notes.forEach { if (it.id in ofChat) archivedAt = maxOf(archivedAt, it.archivedAt ?: 0) }
            complete = complete && found.complete
            after = notes.lastOrNull()?.id ?: after
        } while (notes.size == PAGE)
        if (ids.isNotEmpty() && arrivedMs > archivedAt) {
            commit {
                val now = clock.nowMs()
                ids.forEach { set(NoteSlot(it, ARCHIVED, now), null) }
            }
        }
        return complete
    }

    private suspend fun setChat(
        slot: ChatSlot,
        on: Boolean,
    ): Decided = commit { set(slot, if (on) slot.read(dao) ?: clock.nowMs() else null) }

    private fun isReadable(entry: String): Boolean {
        // The parser's own reading: an entry it finds nothing in does not even match itself.
        val rule = WordSpamRule(listOf(entry), Instant.ofEpochMilli(clock.nowMs()))
        return MessageSorter().tryRule(rule, null, entry) != RuleTrial.NOT_MATCHED
    }

    private suspend fun onMessages(
        seen: List<Seen>?,
        work: suspend Change.(List<Seen>) -> Unit,
    ): Decided =
        when {
            seen == null -> Decided(DecisionOutcome.UNAVAILABLE)
            seen.isEmpty() -> Decided(DecisionOutcome.MESSAGE_CHANGED)
            else -> commit { work(seen) }
        }

    // One transaction. The change number is taken only if something was written.
    private suspend fun commit(work: suspend Change.() -> Unit): Decided {
        val change =
            user.withWriteTransaction {
                val info = checkNotNull(user.dao().info()) { "user.db has no information row" }
                val change = Change(user.dao(), info.lastChange + 1)
                change.work()
                if (change.written.isNotEmpty()) user.dao().putInfo(info.copy(lastChange = change.seq))
                change
            }
        // Two acts can get here in either order, and the newer number stays.
        (change.written + change.kept).forEach { key ->
            lastSet.merge(key, change.seq) { one, other -> maxOf(one, other) }
        }
        val undo = ActUndo(change.seq, change.steps).takeIf { change.steps.isNotEmpty() }
        return Decided(DecisionOutcome.DONE, undo)
    }

    // SPAM-4. In a group no rule or list entry of a member changes.
    private suspend fun Change.notSpam(seen: Seen) {
        val now = clock.nowMs()
        val caughtBy =
            dao.spamRules().filter {
                val ofSender = it.ruleType == SpamRuleType.SENDER && it.value == seen.senderKey
                it.removedAt == null && (ofSender || it.id in seen.wordRuleIds)
            }
        val newestRule = caughtBy.maxOfOrNull { it.createdAt } ?: 0
        onNote(seen, now, SPAM) {
            val newerThan = maxOf(newestRule, it.markedAt ?: 0) + 1
            SpamChoice(null, maxOf(now, newerThan, it.notSpamAt ?: 0))
        }
        val key = seen.senderKey
        if (key != null && !isGroupChat(seen.chatKey)) {
            remove(SpamSlot(SpamRuleType.SENDER, key, now), now)
            enliven(ListSlot(key, SenderList.NOT_SPAM, now), now)
        }
    }
}
