// What a decision can set, each read and written inside a transaction on user.db. A row is read and copied,
// as a write replaces it whole.

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.user.ChatDecisionRow
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderCorrectionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.data.user.UserDao
import com.itoolverse.sabsorted.parser.Category

internal data class Bin(
    val binAt: Long?,
    val identicalCount: Int?,
    val keptAt: Long?,
)

internal data class SpamChoice(
    val markedAt: Long?,
    val notSpamAt: Long?,
)

/** A part of a note that one act sets as a whole. */
internal class NoteField<V>(
    val name: String,
    val blank: V,
    val get: (MessageDecisionRow) -> V,
    /** Whether the part still is what an act wrote, so that Undo may take it back. */
    val same: (V, V) -> Boolean = { one, other -> one == other },
    /** What Undo writes over what is there now; [equalNow] is how many messages are equal, where told. */
    val onto: (now: V, back: V, equalNow: Int?) -> V = { _, back, _ -> back },
    val put: MessageDecisionRow.(V) -> MessageDecisionRow,
)

internal val STAR = NoteField<Long?>("star", null, { it.starredAt }) { copy(starredAt = it) }

internal val ARCHIVED = NoteField<Long?>("archived", null, { it.archivedAt }) { copy(archivedAt = it) }

internal val CATEGORY =
    NoteField<Category?>("category", null, { it.correctedCategory }) { copy(correctedCategory = it) }

// Sync counts copies and sets the time anew when it matches an entry again, neither of which is a later act.
internal val BIN =
    NoteField(
        "bin",
        Bin(null, null, null),
        { Bin(it.binAt, it.identicalCount, it.keptAt) },
        same = { one, other -> (one.binAt == null) == (other.binAt == null) && one.keptAt == other.keptAt },
        // No copy was counted while it was out of the bin. Without a count now, it moves to no other message.
        onto = { now, back, equalNow ->
            if (back.binAt == null) {
                back
            } else {
                back.copy(
                    identicalCount = equalNow?.let { maxOf(it, back.identicalCount ?: 0, now.identicalCount ?: 0) },
                )
            }
        },
    ) { copy(binAt = it.binAt, identicalCount = it.identicalCount, keptAt = it.keptAt) }

internal val SPAM =
    NoteField("spam", SpamChoice(null, null), { SpamChoice(it.markedSpamAt, it.notSpamAt) }) {
        copy(markedSpamAt = it.markedAt, notSpamAt = it.notSpamAt)
    }

/** Goes by the note's own number, so it never reaches the note of another message at the same id. */
internal class NoteSlot<V>(
    val noteId: Long,
    private val field: NoteField<V>,
    private val nowMs: Long,
    /** False for what the app does on its own. */
    private val isAct: Boolean = true,
) : Slot<V> {
    override val key = "note:$noteId:${field.name}"

    // A note goes with its message when that is removed for good: it then reads as blank and takes no write.
    private suspend fun note(dao: UserDao) = dao.notesById(listOf(noteId)).singleOrNull()

    override suspend fun read(dao: UserDao): V = note(dao)?.let(field.get) ?: field.blank

    override fun same(
        one: V,
        other: V,
    ) = field.same(one, other)

    override fun onto(
        now: V,
        back: V,
        equalNow: Int?,
    ) = field.onto(now, back, equalNow)

    override suspend fun write(
        dao: UserDao,
        value: V,
        seq: Long,
    ) {
        val note = note(dao) ?: return
        val decidedSeq = if (isAct) seq else note.decidedSeq
        val written = field.put(note, value)
        dao.updateNote(written.copy(decidedAt = note.decidedAt ?: nowMs, decidedSeq = decidedSeq, changeSeq = seq))
    }
}

/**
 * Whether the note [newId], made by an act in the place of [old], records nothing the person chose while [old]
 * still waits. Writing false gives [old] back what hid its message, and its message too while the new note is
 * still there. An [old] that sync has linked meanwhile may be at a copy, and is left as it is.
 */
internal class StandInSlot(
    val newId: Long,
    private val old: MessageDecisionRow,
    /** Of what the act set on the new note: once the person has set that again, nothing is given back. */
    actKey: String,
    private val nowMs: Long,
) : Slot<Boolean> {
    override val key = "stand-in:$newId"
    override val keys = listOf(key, actKey)

    private suspend fun note(
        dao: UserDao,
        id: Long,
    ) = dao.notesById(listOf(id)).single()

    override suspend fun read(dao: UserDao): Boolean {
        val both = dao.notesById(listOf(newId, old.id))
        if (both.size < 2) return false
        val new = note(dao, newId)
        val chosen =
            with(new) {
                listOf(starredAt, archivedAt, binAt, correctedCategory, notSpamAt, markedSpamAt, keptAt)
            }
        return chosen.all { it == null } && note(dao, old.id).providerId == null
    }

    override suspend fun write(
        dao: UserDao,
        value: Boolean,
        seq: Long,
    ) {
        check(!value) { "only Undo writes this" }
        val new = note(dao, newId)
        val back = note(dao, old.id)
        val isThere = new.providerId == old.providerId
        // The new one first: two notes cannot name one message. Taken back, it has no place among the acts.
        dao.updateNote(
            new.copy(
                providerId = new.providerId.takeUnless { isThere },
                unmatchedSince = if (isThere) nowMs else new.unmatchedSince,
                decidedSeq = null,
                changeSeq = seq,
            ),
        )
        dao.updateNote(
            back.copy(
                providerId = old.providerId.takeIf { isThere },
                unmatchedSince = if (isThere) old.unmatchedSince else back.unmatchedSince,
                binAt = old.binAt,
                identicalCount = old.identicalCount,
                archivedAt = old.archivedAt,
                markedSpamAt = old.markedSpamAt,
                decidedSeq = old.decidedSeq,
                changeSeq = seq,
            ),
        )
    }
}

/** When a rule or list entry was made and removed. A row that is not there is null. */
internal data class Life(
    val createdAt: Long,
    val removedAt: Long?,
)

internal val Life?.isLive get() = this != null && removedAt == null

/** Rows are never deleted, so one that was not there before is marked removed instead. */
internal abstract class LifeSlot(
    private val nowMs: Long,
) : Slot<Life?> {
    override fun restored(
        before: Life?,
        written: Life?,
    ): Life? = before ?: written?.let { Life(it.createdAt, nowMs) }
}

internal class ListSlot(
    val senderKey: String,
    val list: SenderList,
    nowMs: Long,
) : LifeSlot(nowMs) {
    override val key = "list:$list:$senderKey"

    override suspend fun read(dao: UserDao): Life? =
        dao
            .senderRules()
            .firstOrNull { it.senderKey == senderKey && it.list == list }
            ?.let { Life(it.createdAt, it.removedAt) }

    override suspend fun write(
        dao: UserDao,
        value: Life?,
        seq: Long,
    ) {
        val life = checkNotNull(value)
        dao.upsertSenderRule(SenderRuleRow(senderKey, list, life.createdAt, life.removedAt, seq))
    }
}

internal class SpamSlot(
    val type: SpamRuleType,
    private val value: String,
    nowMs: Long,
) : LifeSlot(nowMs) {
    override val key = "spam:$type:$value"

    override suspend fun read(dao: UserDao): Life? =
        dao
            .spamRules()
            .firstOrNull { it.ruleType == type && it.value == this.value }
            ?.let { Life(it.createdAt, it.removedAt) }

    override suspend fun write(
        dao: UserDao,
        value: Life?,
        seq: Long,
    ) {
        val life = checkNotNull(value)
        dao.upsertSpamRule(SpamRuleRow(0, type, this.value, life.createdAt, life.removedAt, seq))
    }
}

internal class CorrectionSlot(
    private val senderKey: String,
    private val category: Category,
    private val createdAt: Long,
) : Slot<Life?> {
    override val key = "correction:$createdAt:$senderKey"

    override suspend fun read(dao: UserDao): Life? =
        dao
            .corrections()
            .firstOrNull { it.senderKey == senderKey && it.createdAt == createdAt }
            ?.let { Life(it.createdAt, it.removedAt) }

    override suspend fun write(
        dao: UserDao,
        value: Life?,
        seq: Long,
    ) {
        val life = checkNotNull(value)
        dao.upsertCorrection(SenderCorrectionRow(senderKey, category, life.createdAt, life.removedAt, seq))
    }

    // Removed at the moment it was made: in force for no message.
    override fun restored(
        before: Life?,
        written: Life?,
    ): Life? = before ?: Life(createdAt, createdAt)
}

internal enum class ChatMark { PINNED, MUTED }

internal class ChatSlot(
    private val chatKey: String,
    private val mark: ChatMark,
) : Slot<Long?> {
    override val key = "chat:$mark:$chatKey"

    private suspend fun row(dao: UserDao) = dao.chatDecisions(listOf(chatKey)).singleOrNull()

    override suspend fun read(dao: UserDao): Long? =
        row(dao)?.let { if (mark == ChatMark.PINNED) it.pinnedAt else it.mutedAt }

    override suspend fun write(
        dao: UserDao,
        value: Long?,
        seq: Long,
    ) {
        val row = row(dao)
        val pinnedAt = if (mark == ChatMark.PINNED) value else row?.pinnedAt
        val mutedAt = if (mark == ChatMark.MUTED) value else row?.mutedAt
        dao.upsertChatDecision(ChatDecisionRow(chatKey, pinnedAt, mutedAt, seq))
    }
}
