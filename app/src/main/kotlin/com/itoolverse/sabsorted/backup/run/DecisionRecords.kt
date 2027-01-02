// The person's choices as records: notes on messages, chats, senders and spam rules.

package com.itoolverse.sabsorted.backup.run

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.ContentMessage
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import java.util.Locale

private class Noted(
    val n: Int,
    val exactPrint: String,
)

private class Wanted(
    val id: Long,
    val exactPrint: String,
)

private fun MessageDecisionRow.ref() = providerId?.let { MessageRef(kind, it) }

/**
 * The number that the message of each note has in the file, so that the note names it and identical ones keep
 * their own. A note of [notes], those there were before the reading, is matched as its message is handed over,
 * as the rest of the app matches one. A note made during the reading is given to its message by ref.
 */
internal class NoteNumbers(
    private val notes: List<MessageDecisionRow>,
) {
    private val wanted =
        HashMap<MessageRef, MutableList<Wanted>>().apply {
            notes.forEach { note ->
                note.ref()?.let { getOrPut(it) { mutableListOf() } += Wanted(note.id, note.exactPrint) }
            }
        }
    private val found = HashMap<Long, Noted>()
    private val others = HashMap<MessageRef, Noted>()

    fun add(message: ContentMessage) {
        val notes = wanted[message.ref]
        if (notes == null) {
            others[message.ref] = Noted(message.record.n, message.exactPrint)
        } else {
            notes
                .filter { message.matches(it.exactPrint) }
                .forEach { found[it.id] = Noted(message.record.n, it.exactPrint) }
        }
    }

    /**
     * The notes, as they were before the reading, of messages that were handed over and whose notes are no longer
     * among [ids]: removed for good since. The file holds the message, so it also holds what was chosen for it,
     * or a restore would bring back a binned message as one of the inbox.
     */
    fun removedSince(ids: Set<Long>) = notes.filter { it.id !in ids && it.id in found }

    /** Null unless the note's message was handed over, and the note is still of it. */
    fun of(note: MessageDecisionRow): Int? {
        val noted = found[note.id] ?: note.ref()?.let(others::get)
        return noted?.takeIf { it.exactPrint == note.exactPrint }?.n
    }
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
): List<BackupRecord> {
    val there = db.backups().messageNotes().mapTo(HashSet()) { it.id }
    return (db.decided() + numbers.removedSince(there))
        // In the order of the person's acts, so that a restore can number them anew in it.
        .sortedBy { it.decidedSeq ?: 0 }
        .map { note(it, numbers.of(it)) }
}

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
