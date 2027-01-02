// The steps of a backup, as docs/data-model.md lists them (DATA-30). Nothing old is removed until the new file
// was read back whole. The writer lock and the databases are not held while the store or the file is read or
// written, so that no message waits for a backup.

package com.itoolverse.sabsorted.backup.run

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.Locks
import com.itoolverse.sabsorted.backup.PhoneContent
import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.KeyFile
import com.itoolverse.sabsorted.backup.file.KeyState
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.settings.SettingsUnavailable
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.BackupFileRow
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException

private const val DAY_MS = 24L * 60 * 60 * 1_000

/** A weekly backup that is 3 days late. */
internal const val OVERDUE_MS = 10 * DAY_MS

/** Left free beside what the file takes: one picture part set aside, and the phone's own needs. */
internal const val SPARE_BYTES = 50L * 1024 * 1024

// A file grows with the messages.
private const val GROWTH = 4

// How Android and its folders word a full disk or quota. Looked for, never kept or logged.
private val NO_ROOM_WORDS = listOf("ENOSPC", "EDQUOT", "No space left", "Quota exceeded")
private const val CAUSES = 5

private fun isOutOfRoom(failed: Throwable) =
    generateSequence(failed) { it.cause }
        .take(CAUSES)
        .any { cause -> NO_ROOM_WORDS.any { cause.message?.contains(it) == true } }

// Android stops a job after ten minutes. Old files are read no longer than this from the start of a run.
private const val TIDY_WITHIN_MS = 8 * 60 * 1000L

// When room is short, old files are read before the backup for no longer than this. It is tried whatever came.
private const val TIDY_BEFORE_MS = 3 * 60 * 1000L

/** The ones that the switch starts. */
private val BY_SWITCH = setOf(RunReason.WEEKLY, RunReason.OVERDUE, RunReason.AGAIN)

/** Whether a backup is late. One dated well after now was made while the clock was wrong, and says nothing. */
internal fun isOverdue(
    lastGoodAt: Long?,
    now: Long,
) = lastGoodAt == null || now - lastGoodAt > OVERDUE_MS || lastGoodAt - now > DAY_MS

/** The run is to end for a moment, or to start again. */
private class Stopped : RuntimeException()

/** Backup was turned off under a run that it had started. */
private class SwitchedOff : RuntimeException()

/** The [number]th run that came to an end of its own: what it held, and how it ended. */
private class Answer(
    val number: Long,
    val holds: Long,
    val end: RunEnd,
)

/** What a run reads and writes. */
@Suppress("LongParameterList") // One for each thing asked of the app.
class RunnerParts(
    val databases: DatabaseAccess,
    val content: PhoneContent,
    val places: BackupPlaces,
    val keyFile: KeyFile,
    val access: SmsAccess,
    val settings: SettingsRepository,
    val notes: BackupNotes,
    val alerts: BackupAlerts,
    val locks: Locks,
    val clock: PhoneClock,
    val appVersion: String,
    /** Messages kept by the app that the phone's store does not hold. */
    val notSaved: suspend () -> Int,
)

@Suppress("TooManyFunctions") // One for each step, and for each way a run ends.
class StepBackupRunner(
    private val parts: RunnerParts,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BackupRunner {
    private val stoppers = MutableStateFlow(0)

    /** Held by the one run there is. The backup lock is also held by work that is no run, and is waited for. */
    private val runs = Mutex()

    /**
     * Held while a file is decided to be good and marked so, and by whatever would end the run. So a stop, a
     * switch-off or another folder is counted before the decision or after the mark, never between them.
     */
    private val gate = Mutex()

    // The record of the run in hand, once it is about to be marked good.
    private var marking: Long? = null

    internal val isStopWanted get() = stoppers.value > 0
    private val changes = AtomicLong()

    /** The [changes] that a good backup has taken into account. */
    @Volatile
    private var covered = 0L
    private val moves = AtomicLong()
    private val offs = AtomicLong()

    /** Read and written only while [runs] is held, but for the number, which a tap looks at. */
    @Volatile
    private var answer: Answer? = null
    private val running = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = running.asStateFlow()

    private val operations = BackupOperation(parts.databases, parts.clock::nowMs)
    private val writing = FileWriting(parts.content, parts.databases, parts.places)
    private val due = Due(parts)
    val firstOn = FirstOn(parts)
    val rotation =
        Rotation(parts.databases, parts.places, parts.keyFile, parts.notes, onUnasked = { parts.alerts.answered() })

    override suspend fun run(
        reason: RunReason,
        outOfTime: () -> Boolean,
    ): RunEnd {
        // Backup turned off from here on ends this run, also one that is stopped and starts again.
        val offAt = offs.get()
        return withContext(dispatcher) {
            when {
                reason == RunReason.ASKED -> {
                    asked(outOfTime)
                }

                !runs.tryLock() -> {
                    RunEnd.Busy
                }

                else -> {
                    try {
                        turns(reason, outOfTime, offAt)
                    } finally {
                        runs.unlock()
                    }
                }
            }
        }
    }

    // A tap during a run waits for it. Its end answers the tap when it held what there was to hold then.
    private suspend fun asked(outOfTime: () -> Boolean): RunEnd {
        val wanted = changes.get()
        val before = answer?.number ?: 0
        return runs.withLock {
            val last = answer?.takeIf { it.number > before && it.holds >= wanted }
            last?.end ?: turns(RunReason.ASKED, outOfTime, offs.get())
        }
    }

    /** Something a backup holds was changed. Told inside [stopFor], before a stopped run goes on. */
    fun changed() {
        changes.incrementAndGet()
    }

    /** The picked folder changed: the run in hand is not to go on into the one before. */
    suspend fun folderMoved() {
        gate.withLock {
            changes.incrementAndGet()
            moves.incrementAndGet()
        }
    }

    suspend fun switchedOff() {
        gate.withLock { offs.incrementAndGet() }
    }

    /** For a look at the status. Needs no turn: it only drops the record of a file that is not there. */
    suspend fun lookForGone() {
        try {
            rotation.dropGone()
        } catch (ignored: DatabaseUnavailable) {
            // The status then shows no backup at all.
        }
    }

    /** A backup that holds what [changed] told of: waits for a running one, and is done when that one did. */
    suspend fun runForChange() {
        val wanted = changes.get()
        val offAt = offs.get()
        withContext(dispatcher) {
            runs.withLock { if (covered < wanted) turns(RunReason.CHANGE, { false }, offAt) }
        }
    }

    private suspend fun turns(
        reason: RunReason,
        outOfTime: () -> Boolean,
        offAt: Long,
    ): RunEnd {
        var end: RunEnd? = null
        var holds = 0L
        // Asked once: a run that was stopped and starts again is still the one that was wanted.
        var isTaken = false
        while (end == null) {
            stoppers.first { it == 0 }
            parts.locks.backup.withLock {
                try {
                    if (stoppers.value == 0) {
                        holds = changes.get()
                        end =
                            guarded {
                                rotation.dropUnfinished()
                                if (reason in BY_SWITCH) {
                                    rotation.dropGone()
                                    // The daily look is where one that was not turned on at a start is.
                                    firstOn.turnOn()
                                }
                                isTaken = isTaken || isWanted(reason)
                                if (isTaken && isStillWanted(reason, offAt)) {
                                    // Old files are large to read: they wait until the backup is made, unless
                                    // what they take up may be what it lacks.
                                    if (isShortOfRoom()) tidyWithin(TIDY_BEFORE_MS, parts.clock.nowMs())
                                    carryOut(reason, outOfTime, offAt)
                                } else {
                                    rotation.rotate { stoppers.value > 0 }
                                    RunEnd.NotWanted
                                }
                            }
                    }
                } finally {
                    running.value = false
                }
            }
        }
        val ended = checkNotNull(end)
        if (ended != RunEnd.NotWanted) answer = Answer((answer?.number ?: 0) + 1, holds, ended)
        return ended
    }

    override suspend fun <T> stopFor(work: suspend () -> T): T {
        gate.withLock { stoppers.update { it + 1 } }
        return try {
            // Held only until the running one has ended; none starts while a stopper is counted.
            parts.locks.backup.withLock {}
            work()
        } finally {
            stoppers.update { it - 1 }
        }
    }

    /**
     * At a start of the app: removes what a run that died left. True when it ended a backup that a process had
     * left, which is then to be made again. Does nothing beside a running one.
     */
    suspend fun cleanUp(): Boolean =
        withContext(dispatcher) {
            if (!parts.locks.backup.tryLock()) return@withContext false
            try {
                val isLeft = operations.endLeft()
                parts.content.clear()
                rotation.dropUnfinished()
                // A backup that was left, or one that waits for this, comes before old files.
                if (!isLeft) rotation.rotate { stoppers.value > 0 || runs.isLocked }
                isLeft
            } catch (ignored: DatabaseUnavailable) {
                // The next run does it.
                false
            } finally {
                parts.locks.backup.unlock()
            }
        }

    // Null when the run was stopped, and is to start again.
    private suspend fun guarded(run: suspend () -> RunEnd?): RunEnd? =
        try {
            run()
        } catch (ignored: DatabaseUnavailable) {
            RunEnd.Failed(BackupProblem.DATA_UNAVAILABLE)
        } catch (ignored: SettingsUnavailable) {
            RunEnd.Failed(BackupProblem.DATA_UNAVAILABLE)
        }

    private suspend fun isWanted(reason: RunReason): Boolean {
        // A tap is carried out also where there was never a key, which it then makes.
        if (reason == RunReason.ASKED) firstOn.keyForTap()
        if (reason != RunReason.ASKED && parts.keyFile.state() == KeyState.NEVER_ON) return false
        return when (reason) {
            RunReason.ASKED, RunReason.CHANGE -> true
            RunReason.AGAIN -> operations.takeSecondTry() && isSwitchedOn()
            RunReason.WEEKLY -> isSwitchedOn()
            RunReason.OVERDUE -> isSwitchedOn() && due.take()
        }
    }

    // Asked again at each attempt and before a file is shown. A tap is carried out whatever the switch says.
    private suspend fun isStillWanted(
        reason: RunReason,
        offAt: Long,
    ) = reason == RunReason.ASKED || (offs.get() == offAt && (reason !in BY_SWITCH || isSwitchedOn()))

    private suspend fun isSwitchedOn() =
        parts.settings.settings
            .first()
            .weeklyBackup

    private suspend fun lastGood(): BackupFileRow? =
        parts.databases.requireUser { db -> db.backups().all().lastOrNull { it.verifiedAt != null } }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Their messages could quote a message.
    private suspend fun carryOut(
        reason: RunReason,
        outOfTime: () -> Boolean,
        offAt: Long,
    ): RunEnd? {
        running.value = true
        val operation = operations.start()
        var isMade = false
        marking = null
        // Not the operation's time: one that was left is taken up again with the time it had.
        val startedAt = parts.clock.nowMs()
        return try {
            val written = backUp(reason, offAt)
            operations.end(operation, OperationState.DONE, null)
            isMade = true
            parts.alerts.good(isAsked = parts.databases.requireUser { db -> db.backups().all().any { it.needsAnswer } })
            tidy(written, startedAt)
            RunEnd.Done
        } catch (stopped: Stopped) {
            operations.end(operation, OperationState.WAITING, null)
            null
        } catch (off: SwitchedOff) {
            operations.end(operation, OperationState.WAITING, null)
            RunEnd.NotWanted
        } catch (cancelled: CancellationException) {
            // A backup that was found good stays done, whatever ends the tidying after it.
            if (!isMade) withContext(NonCancellable) { cut(operation, reason, outOfTime) }
            throw cancelled
        } catch (failed: RunFailed) {
            failed(operation, reason, failed.problem)
        } catch (failed: DatabaseUnavailable) {
            failed(operation, reason, BackupProblem.DATA_UNAVAILABLE)
        } catch (failed: BackupFileException) {
            val isTooMany = failed.problem == FileProblem.OVER_LIMIT
            failed(operation, reason, if (isTooMany) BackupProblem.TOO_MANY else BackupProblem.WRITE_FAILED)
        } catch (denied: SecurityException) {
            failed(operation, reason, BackupProblem.NO_FOLDER)
        } catch (failed: Exception) {
            // A disk that filled up in the middle fails like any write, and is told apart by what is free now.
            val isFull = isOutOfRoom(failed) || !hasRoom()
            failed(operation, reason, if (isFull) BackupProblem.LOW_STORAGE else BackupProblem.WRITE_FAILED)
        }
    }

    // A run that was cancelled before it heard that it was done.
    private suspend fun cut(
        operation: OperationRow,
        reason: RunReason,
        outOfTime: () -> Boolean,
    ) {
        if (isMarkedGood()) {
            // The end came after the mark was saved and before that was heard of.
            operations.end(operation, OperationState.DONE, null)
        } else if (outOfTime()) {
            failed(operation, reason, BackupProblem.OUT_OF_TIME)
        } else {
            operations.end(operation, OperationState.WAITING, null)
        }
    }

    private suspend fun failed(
        operation: OperationRow,
        reason: RunReason,
        problem: BackupProblem,
    ): RunEnd {
        val state =
            when (problem) {
                BackupProblem.NO_ROLE,
                BackupProblem.NO_KEY,
                BackupProblem.NO_FOLDER,
                BackupProblem.NEEDS_PERMISSION,
                BackupProblem.LOW_STORAGE,
                BackupProblem.LOW_WORKING_STORAGE,
                -> OperationState.PAUSED

                BackupProblem.RESTORE_RUNNING -> OperationState.WAITING

                // Over, and nothing waits for it.
                BackupProblem.NOTHING_TO_BACK_UP -> OperationState.DONE

                else -> OperationState.FAILED
            }
        noteRoom(problem)
        operations.end(operation, state, problem)
        // Nothing is told of an automatic run once backup is off.
        if (reason.isAutomatic && isSwitchedOn()) tell(problem, operation)
        return RunEnd.Failed(problem)
    }

    // A permission that was never asked for is no failure to tell of: only one that a backup was made with.
    private suspend fun tell(
        problem: BackupProblem,
        operation: OperationRow,
    ) {
        val last = lastGood()
        if (problem == BackupProblem.NEEDS_PERMISSION && last == null) return
        parts.alerts.failed(problem, last?.verifiedAt ?: operation.createdAt, parts.clock.nowMs())
    }

    // The numbers are of the folder the backup goes to. Of the room to work in, none are known.
    private fun noteRoom(problem: BackupProblem) {
        val counts = parts.notes.counts.value
        when (problem) {
            BackupProblem.LOW_STORAGE -> {
                parts.notes.write(counts.copy(bytesNeeded = bytesNeeded(), bytesFree = parts.places.freeBytes()))
            }

            BackupProblem.LOW_WORKING_STORAGE -> {
                parts.notes.write(counts.copy(bytesNeeded = null, bytesFree = null))
            }

            else -> {}
        }
    }

    private fun bytesNeeded(): Long {
        val last = parts.notes.counts.value.lastBytes
        return last + last / GROWTH + SPARE_BYTES
    }

    private fun hasRoom() = parts.places.freeBytes()?.let { it >= bytesNeeded() } != false

    private suspend fun checkReady(): Protection {
        ensure(parts.access.isReady(), BackupProblem.NO_ROLE)
        ensureNoRestore()
        val protection = parts.keyFile.read() ?: throw RunFailed(BackupProblem.NO_KEY)
        ensure(!parts.places.needsPermission(), BackupProblem.NEEDS_PERMISSION)
        ensure(parts.places.isReady(), BackupProblem.NO_FOLDER)
        ensure(hasRoom(), BackupProblem.LOW_STORAGE)
        return protection
    }

    private suspend fun ensureNoRestore() {
        val isRestoring = parts.databases.requireUser { it.backups().isRestoreRunning() }
        ensure(!isRestoring, BackupProblem.RESTORE_RUNNING)
    }

    private fun ensure(
        condition: Boolean,
        problem: BackupProblem,
    ) {
        if (!condition) throw RunFailed(problem)
    }

    // Between two steps and two records: what ends a run here.
    private fun checkFor(
        reason: RunReason,
        offAt: Long,
    ): suspend () -> Unit {
        val moved = moves.get()
        return {
            currentCoroutineContext().ensureActive()
            if (stoppers.value > 0 || moves.get() != moved) throw Stopped()
            // A run that started with the switch on ends with it. A tap is carried out whatever the switch says.
            if (reason != RunReason.ASKED && offs.get() != offAt) throw SwitchedOff()
        }
    }

    private suspend fun backUp(
        reason: RunReason,
        offAt: Long,
    ): WrittenFile {
        val taken = changes.get()
        val check = checkFor(reason, offAt)
        val protection = checkReady()
        val stamp =
            FileStamp(parts.clock.nowMs(), parts.appVersion, protection) {
                settingsValues(parts.settings.settings.first())
            }
        check()
        var isGood = false
        try {
            val record = reserve(stamp)
            val file = create(record)
            val written = writing.write(file, stamp, check)
            // A file of no message replaces nothing.
            if (written.written.messages == 0) nothing(written, taken)
            val digest = writing.verify(file, stamp, written.written, check)
            val made = record.with(written, digest, countNotSaved())
            check()
            if (!isStillWanted(reason, offAt)) throw SwitchedOff()
            ensureNoRestore()
            val shown = publish(file)
            ensure(parts.access.isReady(), BackupProblem.NO_ROLE)
            marking = record.seq
            gate.withLock {
                // The last look: what came while the file was shown leaves it unmarked, and it is removed.
                check()
                ensure(markGood(made.copy(name = shown.name, uri = file.uri)), BackupProblem.RESTORE_RUNNING)
            }
            isGood = true
            covered = taken
            return written
        } finally {
            if (!isGood) withContext(NonCancellable) { rotation.dropUnfinished() }
        }
    }

    private suspend fun isMarkedGood() =
        parts.databases.requireUser { db -> db.backups().all().any { it.seq == marking && it.verifiedAt != null } }

    // Out of room now, or the last time, which is all that is known where the room is not told.
    private fun isShortOfRoom() = !hasRoom() || parts.notes.counts.value.bytesNeeded != null

    private fun publish(file: PlacedFile) = parts.places.publish(file) ?: throw RunFailed(BackupProblem.WRITE_FAILED)

    // Not nothing to back up when the store holds messages and gave none of them.
    private fun nothing(
        written: WrittenFile,
        taken: Long,
    ): Nothing {
        if (written.unreadable > 0) throw RunFailed(BackupProblem.STORE_UNREADABLE)
        covered = taken
        throw RunFailed(BackupProblem.NOTHING_TO_BACK_UP)
    }

    // The backup is good by now: what fails here is done again by the next run, and undoes nothing.
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Their messages could quote a message.
    private suspend fun tidy(
        written: WrittenFile,
        startedAt: Long,
    ) {
        try {
            note(written)
            // It ends by itself in time: a job that Android stops is run again, which makes one more file.
            tidyWithin(TIDY_WITHIN_MS, startedAt, made = marking)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (later: Exception) {
            // Nothing to tell.
        }
    }

    // A clock that is put back would move the limit away, so that ends it too: the next run goes on with it.
    private suspend fun tidyWithin(
        limitMs: Long,
        startedAt: Long,
        made: Long? = null,
    ) = rotation.rotate(made) { stoppers.value > 0 || parts.clock.nowMs() - startedAt !in 0..limitMs }

    // Null when it cannot be told, which is no reason to give the backup up.
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Their messages could quote a message.
    private suspend fun countNotSaved(): Int? =
        try {
            parts.notSaved()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unknown: Exception) {
            null
        }

    // The record comes before the file, so that no file of ours is without one.
    private suspend fun reserve(stamp: FileStamp): BackupFileRow {
        val found =
            parts.places
                .find()
                .files
                .map { it.name }
        return parts.databases.requireUser { db ->
            val dao = db.backups()
            val taken = (found + dao.all().map { it.name }).toSet()
            val name = backupName(stamp.createdAt, parts.clock.zone(), taken)
            val isProtected = stamp.protection is Protection.Passphrase
            val row = BackupFileRow(name = name, createdAt = stamp.createdAt, isProtected = isProtected)
            row.copy(seq = dao.insert(row))
        }
    }

    private suspend fun create(record: BackupFileRow): PlacedFile {
        val file = parts.places.create(record.name) ?: throw RunFailed(BackupProblem.NO_FOLDER)
        parts.databases.requireUser { db ->
            db.withWriteTransaction {
                db.backups().deleteOtherOfName(file.name, record.seq)
                db.backups().update(record.copy(name = file.name, uri = file.uri))
            }
        }
        return file
    }

    private fun BackupFileRow.with(
        file: WrittenFile,
        digest: String,
        notSaved: Int?,
    ) = copy(
        messageCount = file.written.messages,
        bytes = file.bytes,
        digest = digest,
        leftOutParts = file.leftOutParts,
        notDownloaded = file.notDownloaded,
        notSaved = notSaved,
        unreadable = file.unreadable,
        tooLong = file.tooLong,
        choicesLeftOut = file.written.choicesLeftOut,
    )

    // Verified, what it is without, and marked when it holds less than half of the one before, in one write. False
    // when a restore runs by now.
    private suspend fun markGood(made: BackupFileRow): Boolean {
        val messages = checkNotNull(made.messageCount)
        return parts.databases.requireUser { db ->
            db.withWriteTransaction {
                if (db.backups().isRestoreRunning()) return@withWriteTransaction false
                val all = db.backups().all()
                val before = all.lastOrNull { it.verifiedAt != null }?.messageCount
                // One question at a time: a second mark would keep more files than the four.
                val isDrop = before != null && messages * 2L < before && all.none { it.needsAnswer }
                db.backups().deleteOtherOfName(made.name, made.seq)
                db.backups().update(made.copy(verifiedAt = parts.clock.nowMs(), needsAnswer = isDrop))
                true
            }
        }
    }

    private fun note(file: WrittenFile) {
        val held = parts.notes.counts.value
        parts.notes.write(
            RunCounts(
                lastBytes = file.bytes,
                triedFor = held.triedFor,
                triedDay = held.triedDay,
                isFileUnconfirmed = held.isFileUnconfirmed,
            ),
        )
    }
}
