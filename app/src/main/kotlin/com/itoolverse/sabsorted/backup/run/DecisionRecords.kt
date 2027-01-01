// The person's choices as records: notes on messages, chats, senders and spam rules.

package com.itoolverse.sabsorted.backup.run

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.ContentMessage
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import java.util.Locale

private class Noted(
    val n: Int,
    val exactPrint: String,
)

/**
 * The number that the message of each note has in the file, so that the note names it and identical ones keep
 * their own. [notes] are those there were before the reading: each message is matched as it is handed over, as
 * the rest of the app matches a note to a message.
 */
internal class NoteNumbers(
    notes: List<MessageDecisionRow>,
) {
    private val wanted = notes.filter { it.providerId != null }.groupBy { it.kind to it.providerId }
    private val found = HashMap<Long, Noted>()

    fun add(message: ContentMessage) {
        wanted[message.ref.kind to message.ref.id]
            .orEmpty()
            .filter { message.matches(it.exactPrint) }
            .forEach { found[it.id] = Noted(message.record.n, it.exactPrint) }
    }

    /** Null unless the note's message was handed over, and the note is still of it. */
    fun of(note: MessageDecisionRow): Int? = found[note.id]?.takeIf { it.exactPrint == note.exactPrint }?.n
}

private fun String.lower() = lowercase(Locale.ROOT)

private suspend fun UserDatabase.decided() = backups().messageNotes().filter { it.holdsDecision || it.country != null }

internal suspend fun DatabaseAccess.notes(): List<MessageDecisionRow> = requireUser { it.decided() }

/** Read together in one transaction, and written after it. */
internal suspend fun DatabaseAccess.decisionRecords(numbers: NoteNumbers): List<BackupRecord> =
    requireUser { db -> db.withWriteTransaction { messageNotes(db, numbers) + otherNotes(db) } }

private suspend fun messageNotes(
    db: UserDatabase,
    numbers: NoteNumbers,
): List<BackupRecord> =
    db
        .decided()
        // In the order of the person's acts, so that a restore can number them anew in it.
        .sortedBy { it.decidedSeq ?: 0 }
        .map { note(it, numbers.of(it)) }

private fun note(
    row: MessageDecisionRow,
    n: Int?,
) = BackupRecord.MessageNote(
    n = n,
    kind = if (n == null) row.kind.name.lower() else null,
    fingerprint = row.fingerprint.takeIf { n == null },
    exactPrint = row.exactPrint.takeIf { n == null },
    date = row.dateMs.takeIf { n == null },
    identicalCount = row.identicalCount.takeIf { n == null },
    country = row.country,
    starredAt = row.starredAt,
    archivedAt = row.archivedAt,
    binAt = row.binAt,
    correctedCategory = row.correctedCategory?.name?.lower(),
    notSpamAt = row.notSpamAt,
    markedSpamAt = row.markedSpamAt,
    decidedAt = row.decidedAt,
    keptAt = row.keptAt,
)

// Removed rules and corrections go too: a removed correction still holds for the messages it was in force for.
private suspend fun otherNotes(db: UserDatabase): List<BackupRecord> {
    val dao = db.dao()
    val chats =
        dao
            .allChatDecisions()
            .filter { it.pinnedAt != null || it.mutedAt != null }
            .map { BackupRecord.ChatNote(it.chatKey, it.pinnedAt, it.mutedAt) }
    val senders =
        dao.senderRules().map {
            BackupRecord.SenderNote(
                it.senderKey,
                it.list.name.lower(),
                it.createdAt,
                it.removedAt,
            )
        }
    val corrections =
        dao.corrections().map {
            BackupRecord.CorrectionNote(it.senderKey, it.category.name.lower(), it.createdAt, it.removedAt)
        }
    val spam =
        dao.spamRules().map { BackupRecord.SpamNote(it.ruleType.name.lower(), it.value, it.createdAt, it.removedAt) }
    return chats + senders + corrections + spam
}
