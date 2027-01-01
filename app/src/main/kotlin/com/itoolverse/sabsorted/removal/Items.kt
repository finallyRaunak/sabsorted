// The steps of DATA-22 for one message.

package com.itoolverse.sabsorted.removal

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.identity.isPartUnread
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.DeleteItemRow
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.send.Forgotten

internal sealed interface Took {
    data object Removed : Took

    /** It is no longer what was asked for, and stays. */
    data object Dropped : Took

    /** It could not be told or done now: a later run tries again. */
    data object Left : Took

    data class Paused(
        val wait: RemovalWait,
    ) : Took
}

/** What the store holds where an item was. */
private sealed interface Found {
    class Same(
        val message: StoredMessage,
    ) : Found

    /** The store answered, and that message is not at that id. */
    data object Gone : Found

    /** The store did not answer. */
    data object Silent : Found

    /** The the row may be that message and cannot be told. */
    data object Unsure : Found
}

private val DeleteItemRow.ref get() = MessageRef(kind, providerId)

/** Used under the removal lock. */
@Suppress("TooManyFunctions") // The steps for one item, each with its own checks.
internal class Items(
    private val parts: RemovalParts,
    private val conditions: Conditions,
) {
    /**
     * [mayBeAutomatic] is false where the clock's bookkeeping could not be saved: then only what the person asked
     * for by hand is removed. Where no backup is held off, [isBackupStopped] is false and nothing is deleted.
     */
    suspend fun take(
        item: DeleteItemRow,
        mayBeAutomatic: Boolean,
        isBackupStopped: Boolean,
    ): Took =
        when {
            item.isStarted && look(item) == Found.Gone -> removed(item)
            item.isAutomatic && !mayBeAutomatic -> Took.Left
            else -> held(item) ?: fresh(item, isBackupStopped)
        }

    /** Cleans up the started items whose message is gone, before any longer work. */
    suspend fun cleanGone(items: List<DeleteItemRow>) {
        items.filter { it.isStarted }.forEach { if (look(it) == Found.Gone) removed(it) }
    }

    // What stands in the way of removing this item, as things are now.
    private suspend fun held(item: DeleteItemRow): Took? {
        if (!parts.access.isReady()) return Took.Paused(RemovalWait.NO_ROLE)
        val wait = if (item.isAutomatic) conditions.wait() else null
        return when {
            wait == RemovalWait.RESTORE || wait == RemovalWait.NO_ROLE -> Took.Paused(wait)
            wait != null || !isStillAsked(item) -> Took.Dropped
            else -> null
        }
    }

    private suspend fun isStillAsked(item: DeleteItemRow): Boolean {
        val latest = if (item.isAutomatic) conditions.latestDueBin() ?: return false else Long.MAX_VALUE
        return parts.databases.requireUser { it.isNoteOf(item, latest) }
    }

    // The note still holds the message in the bin as it did when the item was made.
    @Suppress("ReturnCount") // Each early answer is a no.
    private suspend fun UserDatabase.isNoteOf(
        item: DeleteItemRow,
        latestBinAt: Long,
    ): Boolean {
        val note = dao().notesById(listOf(item.decisionId)).singleOrNull() ?: return false
        val binAt = note.binAt ?: return false
        return binAt == item.binAt && binAt <= latestBinAt && note.isAt(item)
    }

    private fun MessageDecisionRow.isAt(item: DeleteItemRow) =
        kind == item.kind && providerId == item.providerId && exactPrint == item.exactPrint

    @Suppress("ReturnCount") // Each early answer deletes nothing.
    private suspend fun fresh(
        item: DeleteItemRow,
        isBackupStopped: Boolean,
    ): Took {
        val found = look(item)
        if (found !is Found.Same) return notSame(found)
        // Only after the first look did it turn out that it can be deleted: a later run does, with the backup stopped.
        if (!isBackupStopped) return Took.Left
        if (item.kind == MessageKind.MMS && !parts.downloads.end(item.ref) { held(item) == null }) {
            return held(item) ?: Took.Left
        }
        return delete(item)
    }

    // A message the person takes out while this waits for the lock stays, with its sends already ended.
    // The guard, then the message: what changes after either is refused by the delete itself. The sends are ended
    // only once all else says yes. Then one last look, "started" and the delete, with no decision in between.
    @Suppress("ReturnCount") // Each early answer deletes nothing.
    private suspend fun delete(item: DeleteItemRow): Took {
        val guard = parts.removing.guard(item.ref) ?: return unsure()
        val found = look(item)
        if (found !is Found.Same) return notSame(found)
        held(item)?.let { return it }
        when (parts.sends.forget(item.ref, item.exactPrint)) {
            Forgotten.SENDING, Forgotten.FAILED -> return Took.Left
            Forgotten.FORGOTTEN -> parts.sends.look()
            Forgotten.NONE -> Unit
        }
        val refused =
            parts.decisionLock.withLock {
                held(item) ?: if (start(item)) {
                    parts.removing.delete(found.message, guard)
                    null
                } else {
                    Took.Dropped
                }
            }
        // Whatever the delete said, what the store holds now tells.
        return refused ?: if (look(item) == Found.Gone) removed(item) else unsure()
    }

    /**
     * Whether [take] may delete now: only then is a running backup worth stopping. A store that does not answer
     * counts as yes, as it may answer a moment later.
     */
    suspend fun mayDelete(
        item: DeleteItemRow,
        mayBeAutomatic: Boolean,
    ): Boolean {
        if ((item.isAutomatic && !mayBeAutomatic) || held(item) != null) return false
        val found = look(item)
        return found is Found.Same || found == Found.Silent
    }

    // "Started" is saved before the delete, with one more look at the note in the same transaction: a message
    // taken out of the bin a moment ago is not deleted.
    private suspend fun start(item: DeleteItemRow): Boolean =
        parts.databases.requireUser { user ->
            user.withWriteTransaction {
                val isAsked = user.isNoteOf(item, Long.MAX_VALUE)
                if (isAsked) user.removals().start(item.operationId, item.decisionId)
                isAsked
            }
        }

    private fun notSame(found: Found): Took = if (found == Found.Gone) Took.Dropped else unsure()

    private fun unsure(): Took = if (parts.access.isReady()) Took.Left else Took.Paused(RemovalWait.NO_ROLE)

    @Suppress("ReturnCount") // Each early answer deletes nothing.
    private suspend fun look(item: DeleteItemRow): Found {
        val read = parts.store.read(listOf(item.ref)) as? StoreAnswer.Rows ?: return Found.Silent
        val message = read.value.firstOrNull { it.ref == item.ref } ?: return Found.Gone
        val own = parts.ownNumbers()
        return when {
            isExactPrintOf(item.exactPrint, message, own) -> Found.Same(message)
            message.isPartUnread() || isPrintOf(item.exactPrint, message, own) -> Found.Unsure
            else -> Found.Gone
        }
    }

    // Step 4. The note and "done" go first, in one short transaction: an item whose row is gone must not stay
    // open, as a new message can be given its id. The rest of what is kept goes after, and is also removed by
    // sync where the process ends in between.
    private suspend fun removed(item: DeleteItemRow): Took {
        parts.databases.requireUser { user ->
            val note = user.dao().notesById(listOf(item.decisionId)).singleOrNull()
            if (note?.exactPrint == item.exactPrint) {
                parts.removeAlert(AlertKey.Row(item.ref, note.dateMs))
            }
            user.withWriteTransaction {
                user.removals().deleteNote(item.decisionId, item.exactPrint)
                user.removals().finish(item.operationId, item.decisionId)
            }
        }
        dropRow(item)
        if (parts.sends.forget(item.ref, item.exactPrint) == Forgotten.FORGOTTEN) parts.sends.look()
        return Took.Removed
    }

    // The row, its values and its words in the search index: only of this very message, as a twin or a newer
    // message at the id keeps its own.
    private suspend fun dropRow(item: DeleteItemRow) =
        parts.writerLock.withLock {
            parts.databases.derived { derived ->
                derived.withWriteTransaction {
                    val rows =
                        derived
                            .dao()
                            .rowsAt(item.kind, listOf(item.providerId))
                            .filter { it.exactPrint == item.exactPrint }
                    if (rows.isNotEmpty()) {
                        derived.dao().deleteRows(rows.map { it.rowId })
                        derived.dao().putState(SyncKey.INDEX_CLEANUP_DUE, true.toString())
                    }
                }
            }
        }
}
