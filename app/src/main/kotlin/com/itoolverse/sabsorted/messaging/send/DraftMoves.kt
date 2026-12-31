package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.user.DraftRow

/** A draft that moved, and its text. [isAfter] where it went after a draft that was there. */
internal class Moved(
    val from: String,
    val text: String,
    val isAfter: Boolean,
)

/** What gathering did. [isLeft] when a draft of the chat could not be moved and is under an old key still. */
internal class Gathered(
    val moved: List<Moved>,
    val isLeft: Boolean,
)

/**
 * The key of a chat changes when an own number or the country of a SIM becomes known, and nothing else moves its
 * draft. Used under the send lock.
 */
internal class DraftMoves(
    private val records: SendRecords,
    private val store: StoreDrafts,
    private val keys: DraftKeys,
    private val clock: () -> Long,
) {
    private class Target(
        val row: DraftRow?,
    )

    /**
     * Moves to [chatKey] each draft whose recipients give that key now, and no longer the key it is under. Null
     * when the drafts cannot be read.
     */
    suspend fun gather(chatKey: String): Gathered? {
        val all = records.read { it.drafts() } ?: return null
        val due = all.filter { it.chatKey != chatKey }.sortedBy { it.updatedAt }.filter { isOf(it, chatKey) }
        val moved = due.mapNotNull { move(it, chatKey) }
        return Gathered(moved, isLeft = moved.size < due.size)
    }

    private suspend fun isOf(
        row: DraftRow,
        chatKey: String,
    ): Boolean {
        val recipients = row.recipients.split('\n').filter { it.isNotEmpty() }
        val now = if (recipients.isEmpty()) null else orNull { keys.chatKeys(recipients) }
        return now != null && chatKey in now && row.chatKey !in now
    }

    // Two sets of files cannot be one draft, and stay apart. Both drafts are settled before either changes.
    private suspend fun move(
        old: DraftRow,
        to: String,
    ): Moved? {
        val target = records.read { Target(it.draft(to)) }
        val kept = target?.row
        val isApart = kept?.attachmentFiles != null && old.attachmentFiles != null
        val isReady =
            target != null && !isApart && store.settle(old.chatKey, old.body) && store.settle(to, kept?.body)
        return if (isReady) moveInto(old, to, kept) else null
    }

    // After a draft that is there already, never over it.
    private suspend fun moveInto(
        old: DraftRow,
        to: String,
        kept: DraftRow?,
    ): Moved? {
        val body = joined(kept?.body.orEmpty(), old.body)
        val row =
            DraftRow(
                chatKey = to,
                recipients = kept?.recipients ?: old.recipients,
                body = body,
                attachmentFiles = kept?.attachmentFiles ?: old.attachmentFiles,
                simSlot = kept?.simSlot,
                updatedAt = clock(),
            )
        val isMoved =
            store.adopt(old.chatKey, to, body) &&
                records.change { dao ->
                    dao.putDraft(row)
                    dao.deleteDraft(old.chatKey)
                } != null
        store.settle(to, if (isMoved) body else kept?.body)
        if (isMoved) store.forget(old.chatKey)
        return if (isMoved) Moved(old.chatKey, old.body, isAfter = kept != null) else null
    }
}

/** Two texts of one draft, each on lines of its own. */
internal fun joined(
    first: String,
    then: String,
) = when {
    first.isEmpty() -> then
    then.isEmpty() -> first
    else -> "$first\n$then"
}
