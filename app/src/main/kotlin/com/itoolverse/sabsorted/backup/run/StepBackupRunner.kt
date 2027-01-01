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
    val rotation = Rotation(parts.databases, parts.places, parts.keyFile)

    override suspend fun run(
        reason: RunReason,
        outOfTime: () -> Boolean,
    ): RunEnd =
        withContext(dispatcher) {
            when {
                reason == RunReason.ASKED -> {
                    asked(outOfTime)
                }

                !runs.tryLock() -> {
                    RunEnd.Busy
                }

                else -> {
                    try {
                        turns(reason, outOfTime)
                    } finally {
                        runs.unlock()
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
            last?.end ?: turns(RunReason.ASKED, outOfTime)
        }
    }

    /** Something a backup holds was changed. Told inside [stopFor], before a stopped run goes on. */
    fun changed() {
        changes.incrementAndGet()
    }

    /** The picked folder changed: the run in hand is not to go on into the one before. */
    fun folderMoved() {
        changes.incrementAndGet()
        moves.incrementAndGet()
    }

    fun switchedOff() {
        offs.incrementAndGet()
    }

    /** A backup that holds what [changed] told of: waits for a running one, and is done when that one did. */
    suspend fun runForChange() {
        val wanted = changes.get()
        withContext(dispatcher) {
            runs.withLock { if (covered < wanted) turns(RunReason.CHANGE) { false } }
        }
    }

    private suspend fun turns(
        reason: RunReason,
        outOfTime: () -> Boolean,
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
                                rotation.rotate()
                                isTaken = isTaken || isWanted(reason)
                                if (isTaken) carryOut(reason, outOfTime) else RunEnd.NotWanted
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
        stoppers.update { it + 1 }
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
                rotation.rotate()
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
        if (parts.keyFile.state() == KeyState.NEVER_ON) return false
        return when (reason) {
            RunReason.ASKED, RunReason.CHANGE -> true
            RunReason.AGAIN -> operations.takeSecondTry()
            RunReason.WEEKLY -> isSwitchedOn()
            RunReason.OVERDUE -> isSwitchedOn() && due.take()
        }
    }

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
    ): RunEnd? {
        running.value = true
        val operation = operations.start()
        return try {
            backUp(reason)
            operations.end(operation, OperationState.DONE, null)
            parts.alerts.good(isAsked = parts.databases.requireUser { db -> db.backups().all().any { it.needsAnswer } })
            RunEnd.Done
        } catch (stopped: Stopped) {
            operations.end(operation, OperationState.WAITING, null)
            null
        } catch (off: SwitchedOff) {
            operations.end(operation, OperationState.WAITING, null)
            RunEnd.NotWanted
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                if (outOfTime()) {
                    failed(operation, reason, BackupProblem.OUT_OF_TIME)
                } else {
                    operations.end(operation, OperationState.WAITING, null)
                }
            }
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
            failed(operation, reason, if (hasRoom()) BackupProblem.WRITE_FAILED else BackupProblem.LOW_STORAGE)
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
                BackupProblem.LOW_STORAGE,
                -> OperationState.PAUSED

                BackupProblem.RESTORE_RUNNING -> OperationState.WAITING

                else -> OperationState.FAILED
            }
        if (problem == BackupProblem.LOW_STORAGE) {
            val counts = parts.notes.counts.value
            parts.notes.write(counts.copy(bytesNeeded = bytesNeeded(), bytesFree = parts.places.freeBytes()))
        }
        operations.end(operation, state, problem)
        // Nothing is told of an automatic run once backup is off.
        if (reason.isAutomatic && isSwitchedOn()) {
            parts.alerts.failed(problem, lastGood()?.verifiedAt ?: operation.createdAt, parts.clock.nowMs())
        }
        return RunEnd.Failed(problem)
    }

    private fun bytesNeeded(): Long {
        val last = parts.notes.counts.value.lastBytes
        return last + last / GROWTH + SPARE_BYTES
    }

    private fun hasRoom() = parts.places.freeBytes()?.let { it >= bytesNeeded() } != false

    private suspend fun checkReady(): Protection {
        ensure(parts.access.isReady(), BackupProblem.NO_ROLE)
        val isRestoring = parts.databases.requireUser { it.backups().isRestoreRunning() }
        ensure(!isRestoring, BackupProblem.RESTORE_RUNNING)
        val protection = parts.keyFile.read() ?: throw RunFailed(BackupProblem.NO_KEY)
        ensure(parts.places.isReady(), BackupProblem.NO_FOLDER)
        ensure(hasRoom(), BackupProblem.LOW_STORAGE)
        return protection
    }

    private fun ensure(
        condition: Boolean,
        problem: BackupProblem,
    ) {
        if (!condition) throw RunFailed(problem)
    }

    // Between two steps and two records: what ends a run here.
    private fun checkFor(reason: RunReason): suspend () -> Unit {
        val moved = moves.get()
        val off = offs.get()
        return {
            currentCoroutineContext().ensureActive()
            if (stoppers.value > 0 || moves.get() != moved) throw Stopped()
            // A run that started with the switch on ends with it. A tap is carried out whatever the switch says.
            if (reason != RunReason.ASKED && offs.get() != off) throw SwitchedOff()
        }
    }

    private suspend fun backUp(reason: RunReason) {
        val taken = changes.get()
        val check = checkFor(reason)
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
            writing.verify(file, stamp, written.written, check)
            check()
            val shown = parts.places.publish(file) ?: throw RunFailed(BackupProblem.WRITE_FAILED)
            if (!parts.access.isReady()) throw RunFailed(BackupProblem.NO_ROLE)
            markGood(record.seq, shown.name, written)
            isGood = true
            covered = taken
            tidy(written)
        } finally {
            if (!isGood) withContext(NonCancellable) { rotation.dropUnfinished() }
        }
    }

    // The backup is good by now: what fails here is done again by the next run, and undoes nothing.
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Their messages could quote a message.
    private suspend fun tidy(written: WrittenFile) {
        try {
            note(written)
            rotation.rotate()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (later: Exception) {
            // Nothing to tell.
        }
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

    // Verified, and marked when it holds less than half of the one before, in one write.
    private suspend fun markGood(
        seq: Long,
        name: String,
        file: WrittenFile,
    ) {
        val messages = file.written.messages
        parts.databases.requireUser { db ->
            db.withWriteTransaction {
                val all = db.backups().all()
                val before = all.lastOrNull { it.verifiedAt != null }?.messageCount
                // One question at a time: a second mark would keep more files than the four.
                val isDrop = before != null && messages * 2L < before && all.none { it.needsAnswer }
                val row = all.first { it.seq == seq }
                val good =
                    row.copy(
                        messageCount = messages,
                        verifiedAt = parts.clock.nowMs(),
                        needsAnswer = isDrop,
                        bytes = file.bytes,
                    )
                db.backups().deleteOtherOfName(name, seq)
                db.backups().update(good.copy(name = name))
            }
        }
    }

    private suspend fun note(file: WrittenFile) {
        val notSaved = parts.notSaved()
        val held = parts.notes.counts.value
        val counts = RunCounts(file.leftOutParts, file.notDownloaded, notSaved, file.bytes)
        parts.notes.write(
            counts.copy(unreadable = file.unreadable, triedFor = held.triedFor, triedDay = held.triedDay),
        )
    }
}
