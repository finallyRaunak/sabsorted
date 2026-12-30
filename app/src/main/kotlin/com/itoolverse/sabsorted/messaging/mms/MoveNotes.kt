// Step 6, first half: what the person did to the notice is moved to the message, in one transaction of user.db.

package com.itoolverse.sabsorted.messaging.mms

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDao
import java.util.UUID

/**
 * Moves the note of the notice, which was at [noticeId] and dated [noticeDateMs], to [message]. False when it
 * could not be done, and then the notice must stay.
 */
internal suspend fun DownloadParts.moveNotes(
    noticeId: Long,
    noticeDateMs: Long,
    message: StoredMessage,
): Boolean {
    val own = ownNumbers()
    val prints = printsOf(message, own)
    // Counted before the locks, as the store is asked.
    val same =
        (messages.readAt(MessageKind.MMS, message.dateMs) as? StoreAnswer.Rows)
            ?.value
            ?.count { isPrintOf(prints.exact, it, own) } ?: return false
    return writerLock.withLock {
        orNull {
            databases.user { db ->
                db.withWriteTransaction {
                    val dao = db.dao()
                    val old = dao.noteAt(noticeId)?.takeIf { it.dateMs == noticeDateMs }
                    if (old != null) {
                        val moved =
                            old.copy(
                                providerId = message.ref.id,
                                fingerprint = prints.fingerprint,
                                exactPrint = prints.exact,
                                recipe = PRINT_RECIPE,
                                dateMs = message.dateMs,
                                identicalCount = if (old.binAt == null) old.identicalCount else maxOf(same, 1),
                                unmatchedSince = null,
                            )
                        dao.move(old, moved, dao.noteAt(message.ref.id), clock())
                    }
                    true
                }
            }
        } == true
    }
}

private suspend fun UserDao.noteAt(id: Long) = notesAt(MessageKind.MMS, listOf(id)).singleOrNull()

/** [there] is a note already made of the message: it keeps what it has and takes what it lacks. */
private suspend fun UserDao.move(
    old: MessageDecisionRow,
    moved: MessageDecisionRow,
    there: MessageDecisionRow?,
    nowMs: Long,
) {
    val info = info() ?: ensureInfo(UUID.randomUUID().toString())
    val seq = info.lastChange + 1
    if (there == null) {
        updateNote(moved.copy(changeSeq = seq))
    } else {
        // No note is deleted: the old one is left at no message, and first, as two cannot name one.
        updateNote(old.copy(providerId = null, unmatchedSince = nowMs, changeSeq = seq))
        updateNote(there.filledFrom(moved).copy(changeSeq = seq))
    }
    putInfo(info.copy(lastChange = seq))
}

private fun MessageDecisionRow.filledFrom(other: MessageDecisionRow) =
    copy(
        starredAt = starredAt ?: other.starredAt,
        archivedAt = archivedAt ?: other.archivedAt,
        binAt = binAt ?: other.binAt,
        identicalCount = identicalCount ?: other.identicalCount,
        correctedCategory = correctedCategory ?: other.correctedCategory,
        country = country ?: other.country,
        notSpamAt = notSpamAt ?: other.notSpamAt,
        markedSpamAt = markedSpamAt ?: other.markedSpamAt,
        decidedAt = decidedAt ?: other.decidedAt,
        decidedSeq = decidedSeq ?: other.decidedSeq,
        keptAt = keptAt ?: other.keptAt,
    )
