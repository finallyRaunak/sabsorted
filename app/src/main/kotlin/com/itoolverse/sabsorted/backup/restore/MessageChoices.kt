// The choices a file holds of single messages, joined to the phone's notes (DATA-31). What the person chose on
// this phone wins, and no message ends up hidden more often than the file or the phone had it.

package com.itoolverse.sabsorted.backup.restore

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.parser.Category

/** Few, so that the hold that writes them is short. */
internal const val NOTES_AT_ONCE = 50

private enum class Hidden(
    val column: String,
) {
    BINNED("binned"),
    ARCHIVED("archived"),
    SPAM("spam"),
    ;

    fun of(note: BackupRecord.MessageNote): Long? =
        when (this) {
            BINNED -> note.binAt
            ARCHIVED -> note.archivedAt
            SPAM -> note.markedSpamAt
        }

    fun isOn(note: MessageDecisionRow): Boolean =
        when (this) {
            BINNED -> note.binAt
            ARCHIVED -> note.archivedAt
            SPAM -> note.markedSpamAt
        } != null
}

/** Noted while the file is gone through once, before any of them is applied. */
internal fun noteChoice(
    scratch: Scratch,
    note: BackupRecord.MessageNote,
) {
    val n = note.n
    if (n == null) {
        val print = note.exactPrint ?: return
        scratch.run(
            "INSERT INTO orphan (print, decided, binned, archived, spam) VALUES (?, ?, ?, ?, ?)",
            print,
            note.isDecision || note.decidedAt != null,
            note.binAt != null,
            note.archivedAt != null,
            note.markedSpamAt != null,
        )
    } else {
        scratch.run(
            "INSERT INTO note (n, decided, binned, archived, spam) VALUES (?, ?, ?, ?, ?)",
            n,
            note.isDecision || note.decidedAt != null,
            note.binAt != null,
            note.archivedAt != null,
            note.markedSpamAt != null,
        )
    }
}

private val MessageDecisionRow.isDecision: Boolean
    get() = listOf(starredAt, archivedAt, binAt, correctedCategory, notSpamAt, markedSpamAt).any { it != null }

private val BackupRecord.MessageNote.isDecision: Boolean
    get() = listOf(starredAt, archivedAt, binAt, correctedCategory, notSpamAt, markedSpamAt).any { it != null }

@Suppress("LongParameterList") // What it reads and writes.
internal class MessageChoices(
    private val store: MessageStore,
    private val databases: DatabaseAccess,
    private val lock: WriterLock,
    private val catchUp: CatchUp,
    private val clock: PhoneClock,
    private val own: OwnNumbers,
    /** The same file was restored before. */
    private val isKnown: Boolean,
) {
    /** Decisions left out for a name this version does not know. */
    var unknown = 0
        private set

    /** Applies [notes], at most [NOTES_AT_ONCE]. [recipe] is that of the file's prints. */
    suspend fun apply(
        notes: List<BackupRecord.MessageNote>,
        pairing: Pairing,
        scratch: Scratch,
        recipe: Int?,
    ) {
        val refs = notes.mapNotNull { note -> note.n?.let(pairing::partnerOf)?.ref }
        val found = if (refs.isEmpty()) emptyList() else store.read(refs).orSilent()
        val messages = found.associateBy { it.ref }
        lock.withLock {
            ensure(catchUp.runLocked())
            databases.requireUser { user ->
                user.withWriteTransaction {
                    val info = checkNotNull(user.dao().info())
                    val turn = Turn(user, scratch, info.lastChange)
                    notes.forEach { note ->
                        val n = note.n
                        if (n == null) {
                            if (recipe == PRINT_RECIPE) turn.waiting(note)
                            return@forEach
                        }
                        val partner = pairing.partnerOf(n) ?: return@forEach
                        val message = messages[partner.ref] ?: return@forEach
                        // The id may hold another message by now: nothing is put on that one.
                        if (printsOf(message, own).exact != pairing.phonePrintOf(partner.ref)) return@forEach
                        turn.put(n, note, message, partner.isCompatibleOnly)
                    }
                    if (turn.last > info.lastChange) user.dao().putInfo(info.copy(lastChange = turn.last))
                }
            }
            ensure(catchUp.runLocked())
        }
    }

    private fun ensure(isThere: Boolean) {
        if (!isThere) throw Halt(RestoreProblem.DATA_UNAVAILABLE)
    }

    // One transaction on user.db. Each note takes its own change number, in the order of the file, which is the
    // order the person made the decisions in.
    private inner class Turn(
        private val user: UserDatabase,
        private val scratch: Scratch,
        before: Long,
    ) {
        /** The change number last taken. */
        var last = before
            private set

        suspend fun put(
            n: Int,
            note: BackupRecord.MessageNote,
            message: StoredMessage,
            isCompatibleOnly: Boolean,
        ) {
            val mine = noteAt(message)
            val prints = printsOf(message, own)
            val base =
                mine ?: MessageDecisionRow(
                    kind = message.ref.kind,
                    providerId = message.ref.id,
                    fingerprint = prints.fingerprint,
                    exactPrint = prints.exact,
                    recipe = PRINT_RECIPE,
                    dateMs = message.dateMs,
                    changeSeq = 0,
                )
            val merged =
                when {
                    // What the person has acted on stays as it is, also where it is empty.
                    base.decidedAt != null -> base.copy(country = base.country ?: note.country)

                    else -> joined(n, base, note, isCompatibleOnly, message)
                }
            val isNothing = mine == null && !merged.holdsDecision && merged.country == null
            if (merged == mine || isNothing) return
            val number = ++last
            val isNewlyDecided = merged.decidedAt != null && base.decidedAt == null
            val row =
                merged.copy(changeSeq = number, decidedSeq = if (isNewlyDecided) number else merged.decidedSeq)
            if (mine == null) user.dao().insertNote(row) else user.dao().updateNote(row)
        }

        // An id can be given to another message: a note of that one is let go, to wait for its own.
        private suspend fun noteAt(message: StoredMessage): MessageDecisionRow? {
            val found = user.dao().notesAt(message.ref.kind, listOf(message.ref.id)).singleOrNull()
            if (found == null || isPrintOf(found.exactPrint, message, own)) return found
            val number = ++last
            user.dao().updateNote(found.copy(providerId = null, unmatchedSince = clock.nowMs(), changeSeq = number))
            return null
        }

        // A message that is only compatible may be another: it gets nothing that hides it (DATA-42).
        @Suppress("CyclomaticComplexMethod") // One line for each field of a note.
        private suspend fun joined(
            n: Int,
            base: MessageDecisionRow,
            note: BackupRecord.MessageNote,
            isCompatibleOnly: Boolean,
            message: StoredMessage,
        ): MessageDecisionRow {
            val hide =
                if (isCompatibleOnly) {
                    emptySet()
                } else {
                    Hidden.entries.filterTo(
                        HashSet(),
                    ) { may(it, n, base, note) }
                }
            val correction = named<Category>(note.correctedCategory)
            if (correction == null && note.correctedCategory != null) unknown++
            val merged =
                base.copy(
                    starredAt = base.starredAt ?: note.starredAt,
                    correctedCategory = base.correctedCategory ?: correction,
                    notSpamAt = base.notSpamAt ?: note.notSpamAt,
                    keptAt = base.keptAt ?: note.keptAt,
                    country = base.country ?: note.country,
                    archivedAt = base.archivedAt ?: note.archivedAt.takeIf { Hidden.ARCHIVED in hide },
                    markedSpamAt = base.markedSpamAt ?: note.markedSpamAt.takeIf { Hidden.SPAM in hide },
                    // The days in the bin count from now.
                    binAt = base.binAt ?: clock.nowMs().takeIf { Hidden.BINNED in hide },
                )
            val isBinnedNow = merged.binAt != null && base.binAt == null
            // Nothing is marked decided that holds no decision, unless the file's note is an empty one by itself.
            val decidedAt =
                when {
                    merged.isDecision -> note.decidedAt ?: clock.nowMs()
                    !note.isDecision && !isCompatibleOnly -> note.decidedAt
                    else -> null
                }
            return merged.copy(
                identicalCount = if (isBinnedNow) identical(message) else merged.identicalCount,
                decidedAt = decidedAt,
            )
        }

        @Suppress("ReturnCount") // Nothing to hide, enough hidden, then the copies acted on.
        private suspend fun may(
            hidden: Hidden,
            n: Int,
            base: MessageDecisionRow,
            note: BackupRecord.MessageNote,
        ): Boolean {
            if (hidden.of(note) == null || hidden.isOn(base)) return false
            val held =
                user
                    .dao()
                    .notesByFingerprint(listOf(base.fingerprint))
                    .filter { it.exactPrint == base.exactPrint }
            val print =
                scratch.rows("SELECT print FROM file WHERE n = ?", n) { it.getText(0) }.single()
            if (isSettled(held) || held.count(hidden::isOn) >= inFile(print, hidden.column)) return false
            // A copy the person acted on may be one they showed again, and counts against the file's.
            return held.count { it.decidedAt != null } < inFile(print, "decided")
        }

        // Of a file restored before, every choice was taken or left then. Taken now, one could hide a message to make
        // up for a twin that the person has shown since.
        private fun isSettled(held: List<MessageDecisionRow>) = isKnown && held.any { it.decidedAt != null }

        private fun identical(message: StoredMessage): Int {
            val print = printsOf(message, own).exact
            return scratch
                .number("SELECT COUNT(*) FROM phone WHERE kind = ? AND print = ?", message.ref.kind.name, print)
                ?.toInt() ?: 1
        }

        // For a message the file does not hold: it waits for one, as any note whose message is away.
        @Suppress("ReturnCount", "CyclomaticComplexMethod") // Each return is a note with nothing to keep.
        suspend fun waiting(note: BackupRecord.MessageNote) {
            val kind = named<MessageKind>(note.kind) ?: return Unit.also { unknown++ }
            val print = note.exactPrint
            if (note.correctedCategory != null && named<Category>(note.correctedCategory) == null) unknown++
            if (note.fingerprint == null || print == null || note.date == null) return
            val held = user.dao().notesByFingerprint(listOf(note.fingerprint)).filter { it.exactPrint == print }
            if (isSettled(held) || !isWanted(note, held)) return
            val hide = Hidden.entries.filterTo(HashSet()) { it.of(note) != null && isRoomFor(it, print, held) }
            val row =
                MessageDecisionRow(
                    kind = kind,
                    providerId = null,
                    fingerprint = note.fingerprint,
                    exactPrint = print,
                    recipe = PRINT_RECIPE,
                    dateMs = note.date,
                    starredAt = note.starredAt,
                    archivedAt = note.archivedAt.takeIf { Hidden.ARCHIVED in hide },
                    binAt = clock.nowMs().takeIf { Hidden.BINNED in hide },
                    identicalCount = note.identicalCount,
                    correctedCategory = named<Category>(note.correctedCategory),
                    country = note.country,
                    notSpamAt = note.notSpamAt,
                    markedSpamAt = note.markedSpamAt.takeIf { Hidden.SPAM in hide },
                    keptAt = note.keptAt,
                    unmatchedSince = clock.nowMs(),
                    changeSeq = 0,
                )
            val isEmptyByItself = !note.isDecision && note.decidedAt != null
            val decidedAt = if (row.isDecision || isEmptyByItself) note.decidedAt ?: clock.nowMs() else null
            if (decidedAt == null && row.keptAt == null && row.country == null) return
            val number = ++last
            user.dao().insertNote(
                row.copy(decidedAt = decidedAt, decidedSeq = decidedAt?.let { number }, changeSeq = number),
            )
        }

        // The phone's decisions on this message come first, whatever they say: the person may have changed what an
        // earlier run brought. So the file's are added only up to as many as it holds itself.
        private fun isWanted(
            note: BackupRecord.MessageNote,
            held: List<MessageDecisionRow>,
        ): Boolean {
            if (!note.isDecision && note.decidedAt == null) {
                return held.none { it.country == note.country && it.keptAt == note.keptAt }
            }
            return held.count { it.decidedAt != null } < inFile(note.exactPrint.orEmpty(), "decided")
        }

        // No more of identical messages are hidden than the file hid.
        private fun isRoomFor(
            hidden: Hidden,
            print: String,
            held: List<MessageDecisionRow>,
        ): Boolean = held.count(hidden::isOn) < inFile(print, hidden.column)

        // How many notes of the file of messages with [print], waiting or named, have [column] set.
        private fun inFile(
            print: String,
            column: String,
        ): Long {
            val alone = "SELECT COUNT(*) FROM orphan WHERE print = ? AND $column = 1"
            // The file's table outside: else every note would be looked through for each one.
            val named = "SELECT COUNT(*) FROM file f CROSS JOIN note t ON t.n = f.n WHERE f.print = ? AND t.$column = 1"
            return (scratch.number(alone, print) ?: 0) + (scratch.number(named, print) ?: 0)
        }
    }
}
