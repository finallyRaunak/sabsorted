// The life of a restore as an operation in user.db: agreed to, run, waiting, done or failed. Whatever ends the
// process, the operation tells the next one what to do.

package com.itoolverse.sabsorted.backup.restore

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupKey
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.RecordSource
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.xml.XmlSource
import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.data.user.RestoreStateRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

private const val LOOK_FILE = "look.db"
private const val RUN_FILE = "restore.db"

// Waits for storage that came to their end, for one restore; starts of the app and resumes are not counted. With
// the delays that is about a day of waiting at the least. After that a start of the app or the person goes on.
private const val MOST_ROOM_WAITS = 8

// On a finished restore: its settings were asked for and are still to be saved.
private val OWED_PROBLEM = RestoreProblem.SETTINGS_NOT_SAVED
private val OWED = OWED_PROBLEM.name

private fun problemOf(problem: FileProblem): RestoreProblem =
    when {
        // Told by name, as the reader may not have it yet.
        problem.name == "NO_ROOM" -> RestoreProblem.STORAGE_FULL

        problem == FileProblem.UNREADABLE || problem == FileProblem.TOO_LITTLE_MEMORY -> RestoreProblem.FILE_UNREADABLE

        else -> RestoreProblem.FILE_BROKEN
    }

@Suppress("TooManyFunctions") // The operations of [Restores] and their steps.
class RestoreEngine(
    private val phone: RestorePhone,
    private val data: RestoreData,
    private val host: RestoreHost,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : Restores {
    private val owner = UUID.randomUUID().toString()
    private val told = MutableStateFlow(RestoreProgress())
    override val progress: Flow<RestoreProgress> = told

    // Counts the stops asked for, so that a run queued before one still hears of it.
    private val stops = AtomicInteger()

    // One preview at a time, as they share a working file.
    private val looking = Mutex()

    // For a phone that cannot keep a key: until the process ends.
    private var heldKey: Pair<Long, BackupKey>? = null

    override suspend fun look(
        source: FileToRestore,
        unlock: Unlock,
    ): Looked =
        try {
            withContext(dispatcher) { looking.withLock { looked(source, unlock) } }
        } finally {
            // Also where this was cancelled while it waited for another preview.
            host.files.forget(unlock)
        }

    private suspend fun looked(
        source: FileToRestore,
        unlock: Unlock,
    ): Looked =
        try {
            counted(source, unlock)
        } catch (refused: BackupFileException) {
            Looked.Refused(refused.problem)
        } catch (halted: Halt) {
            Looked.Unable(halted.problem)
        } catch (ignored: StoreSilent) {
            val isReady = phone.access.isReady()
            Looked.Unable(if (isReady) RestoreProblem.STORE_UNREADABLE else RestoreProblem.NO_ROLE)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            // Such as a failed write of the working file. Its message may name a file.
            @Suppress("TooGenericExceptionCaught", "SwallowedException") failed: Exception,
        ) {
            Looked.Unable(unexpected())
        } finally {
            Scratch.delete(File(host.folder, LOOK_FILE))
        }

    private suspend fun counted(
        file: FileToRestore,
        unlock: Unlock,
    ): Looked {
        if (!phone.access.isReady()) return Looked.Unable(RestoreProblem.NO_ROLE)
        val source = host.files.open(file, unlock)
        val keeps = host.xmlKeeps.takeIf { file.source == RestoreSource.XML }
        return Scratch.open(host.driver, File(host.folder, LOOK_FILE)).use { scratch ->
            val (pairing, gone) = goThrough(source, phone, scratch, phone.ownNumbers(), keeps)
            val counts =
                RestoreCounts(
                    pairing.inFile(),
                    pairing.inFile() - pairing.toAdd(),
                    pairing.toAdd(),
                    gone.skipped,
                    gone.leftOutParts,
                )
            Looked.Ready(file, counts, gone.isDamaged, source.id, host.files.keyOf(file, unlock))
        }
    }

    @Suppress("ReturnCount") // Each early answer begins nothing.
    override suspend fun begin(
        looked: Looked,
        withSettings: Boolean,
        messagesOnly: Boolean,
    ): Boolean {
        val ready = looked as? Looked.Ready ?: return false
        if ((ready.isDamaged && !messagesOnly) || !phone.access.isReady()) return false
        // Nothing is removed for good while this is decided and written down.
        val isBegun =
            host.locks.removal.withLock {
                endAll()
                var isWritten = false
                if (suspendRemoval()) {
                    // So that the key is not taken for a leftover before it is written down.
                    host.locks.restore.withLock {
                        host.withBackupStopped { isWritten = written(ready, withSettings, messagesOnly) }
                    }
                }
                // Again: a limit confirmed as this began may have lifted it before there was an operation to see.
                if (isWritten) data.phoneState.update { it.copy(restoreSuspendsPurge = true) }
                isWritten
            }
        if (isBegun) {
            // One that is pending was for the restore before, and may be hours away.
            host.dropRoomWait()
            host.schedule()
        }
        return isBegun
    }

    // Until this restore has finished with the file's limit saved: however else it ends, nothing is removed by a
    // limit that was confirmed before the messages it brought.
    private suspend fun suspendRemoval(): Boolean =
        data.phoneState.update { it.copy(restoreSuspendsPurge = true, confirmedBinLimit = null) }

    private suspend fun written(
        ready: Looked.Ready,
        withSettings: Boolean,
        messagesOnly: Boolean,
    ): Boolean {
        val id = Random.nextLong(1, Long.MAX_VALUE)
        val now = phone.clock.nowMs()
        heldKey = ready.key?.let { id to it }
        val wrapped = ready.key?.let(host.files::wrap)
        return data.databases.user { user ->
            user.withWriteTransaction {
                // Another file's restore takes the place of what an earlier one still had to save.
                forgetOwed(user)
                user.restores().insertOperation(
                    OperationRow(id, OperationType.RESTORE, OperationState.RUNNING, owner, now, now),
                )
                user.restores().insertState(
                    RestoreStateRow(
                        operationId = id,
                        source = ready.file.source,
                        fileUri = ready.file.uri,
                        headerHash = idText(ready.id),
                        wrappedKey = wrapped,
                        withSettings = withSettings && !messagesOnly,
                        messagesOnly = messagesOnly,
                        writingRecord = null,
                        writingTrId = null,
                    ),
                )
                true
            }
        } == true
    }

    override suspend fun stop() = endAll()

    /**
     * Deletes what a process that ended left behind, unless it is in use: the working files, and a half written
     * draft that Android's store would not delete when its restore was ended.
     */
    suspend fun clearLeftovers() {
        // Each working file only while nothing reads or writes it: this runs beside previews and restores.
        val isNotLooking = looking.tryLock()
        try {
            if (isNotLooking) Scratch.delete(File(host.folder, LOOK_FILE))
            if (host.locks.restore.tryLock()) {
                try {
                    clearRunLeftovers(isNotLooking)
                } finally {
                    host.locks.restore.unlock()
                }
            }
        } finally {
            if (isNotLooking) looking.unlock()
        }
    }

    // Under the restore lock.
    private suspend fun clearRunLeftovers(isNotLooking: Boolean) {
        // A preview of an XML file holds its pictures in the same folder as a run does.
        if (isNotLooking) XmlSource.clearLeftovers(host.folder)
        Scratch.delete(File(host.folder, RUN_FILE))
        data.databases.user { deleteDrafts(it.restores().all()) }
        tellOwed()
        dropKeys()
    }

    // So that a new process shows it too.
    private suspend fun tellOwed() {
        if (owed() == null) return
        told.update { if (it.state == null) it.with(state = OperationState.DONE, problem = OWED_PROBLEM) else it }
    }

    // The finished restore whose settings are still to be saved. There is at most one.
    private suspend fun owed(): RestoreStateRow? =
        data.databases.user { user ->
            user.restores().all().firstOrNull { user.sends().operation(it.operationId)?.errorCode == OWED }
        }

    // Through RUNNING and back, in one write, so that no one sees it unfinished.
    private suspend fun forgetOwed(user: UserDatabase) {
        user.restores().all().forEach {
            val operation = user.sends().operation(it.operationId) ?: return@forEach
            if (operation.errorCode != OWED || operation.state != OperationState.DONE) return@forEach
            val now = phone.clock.nowMs()
            user.restores().claim(operation.id, OperationState.DONE, owner, now)
            user.restores().leaveRunning(operation.id, owner, OperationState.DONE, null, now)
        }
    }

    override suspend fun retrySettings(): Boolean =
        withContext(dispatcher) {
            // Asked before any lock too: with nothing owed, nothing is to wait behind a run.
            if (owed() == null) return@withContext false
            // Removal's lock too, so that no new restore begins between the write and what lifts the hold.
            host.locks.removal.withLock {
                host.locks.restore.withLock { saveOwed().also { dropKeys() } }
            }
        }

    @Suppress("ReturnCount") // Each early answer saves nothing.
    private suspend fun saveOwed(): Boolean {
        val state = owed() ?: return false
        val applied =
            try {
                val choices = FileChoices()
                val end = sourceOf(state).each { if (it is BackupRecord.Settings) choices.take(it) }
                if (end !is ReadEnd.Complete) return false
                applySettings(data, choices.settings)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (
                // The file or its key is not to be had now. The message may name the file.
                @Suppress("TooGenericExceptionCaught", "SwallowedException") failed: Exception,
            ) {
                return false
            }
        if (!applied.isSaved) return false
        val isNoted =
            data.databases.user { user ->
                user.withWriteTransaction { forgetOwed(user) }
                true
            } == true
        if (!isNoted) return false
        told.update { it.with(state = OperationState.DONE, problem = null) }
        liftHold(applied.limit)
        return true
    }

    // A run hears of it between two messages; its lock is then free.
    private suspend fun endAll() {
        stops.incrementAndGet()
        host.locks.restore.withLock {
            data.databases.user { user ->
                val unfinished = user.restores().unfinished()
                if (unfinished.isNotEmpty()) deleteDrafts(user.restores().all())
                unfinished.forEach {
                    user.restores().end(it.id, it.state, RestoreProblem.ENDED.name, phone.clock.nowMs())
                }
                if (unfinished.isNotEmpty()) told.value = RestoreProgress(OperationState.FAILED, RestoreProblem.ENDED)
            }
            dropKeys()
        }
    }

    // Under the restore lock. With user.db not to be had nothing is known, and every key stays.
    private suspend fun dropKeys() {
        data.databases.user { user ->
            val unfinished =
                user
                    .restores()
                    .unfinished()
                    .map { it.id }
                    .toSet()
            val states = user.restores().all()
            val waiting =
                states.lastOrNull { it.operationId in unfinished }
                    ?: states.firstOrNull { user.sends().operation(it.operationId)?.errorCode == OWED }
            val kept = waiting?.wrappedKey
            if (waiting == null) heldKey = null
            host.files.dropKeys(kept)
        }
    }

    override suspend fun unlock(unlock: Unlock): Boolean =
        withContext(dispatcher) {
            try {
                val isTaken = host.locks.restore.withLock { takeKey(unlock) }
                if (isTaken) host.schedule()
                isTaken
            } catch (ignored: BackupFileException) {
                false
            } finally {
                host.files.forget(unlock)
            }
        }

    @Suppress("ReturnCount") // Each early answer takes no key.
    private suspend fun takeKey(unlock: Unlock): Boolean {
        val state =
            data.databases.user { user ->
                user
                    .restores()
                    .unfinished()
                    .lastOrNull()
                    ?.let { user.restores().state(it.id) }
            } ?: owed() ?: return false
        val file = FileToRestore(state.source, state.fileUri)
        val key = host.files.keyOf(file, unlock) ?: return false
        if (idText(host.files.open(file, Unlock.Key(key)).id) != state.headerHash) return false
        heldKey = state.operationId to key
        val wrapped = host.files.wrap(key)
        data.databases.requireUser { it.restores().setKey(state.operationId, wrapped) }
        dropKeys()
        return true
    }

    // Only the file the person agreed to, and only with its key.
    @Suppress("ThrowsCount") // One for each reason not to read the file.
    private fun sourceOf(state: RestoreStateRow): RecordSource {
        val key =
            state.wrappedKey?.let(host.files::unwrap)
                ?: heldKey?.takeIf { it.first == state.operationId }?.second
        if (key == null && state.wrappedKey != null) throw Halt(RestoreProblem.PASSPHRASE_NEEDED)
        val source =
            try {
                host.files.open(FileToRestore(state.source, state.fileUri), key?.let(Unlock::Key) ?: Unlock.None)
            } catch (refused: BackupFileException) {
                val isLocked = key == null && refused.problem == FileProblem.WRONG_PASSPHRASE_OR_DAMAGED
                if (isLocked) throw Halt(RestoreProblem.PASSPHRASE_NEEDED)
                throw refused
            }
        if (idText(source.id) != state.headerHash) throw Halt(RestoreProblem.FILE_UNREADABLE)
        return source
    }

    override suspend fun countRoomWait() {
        data.databases.user { user ->
            val waiting = user.restores().unfinished().lastOrNull() ?: return@user
            user.backups().setAttempts(waiting.id, waiting.attempts + 1)
        }
    }

    override suspend fun isUnfinished(): Boolean =
        data.databases.user { it.restores().unfinished().isNotEmpty() } != false

    override suspend fun goOn() {
        val seen = stops.get()
        withContext(dispatcher) {
            host.locks.restore.withLock {
                if (stops.get() == seen && isUnfinished()) {
                    var operation: OperationRow? = null
                    host.withBackupStopped { operation = claimed() }
                    operation?.let { run(it, seen) }
                }
                dropKeys()
            }
        }
    }

    // The newest unfinished one is run, and any older is over.
    private suspend fun claimed(): OperationRow? =
        data.databases.user { user ->
            val unfinished = user.restores().unfinished()
            val now = phone.clock.nowMs()
            unfinished.dropLast(1).forEach { user.restores().end(it.id, it.state, RestoreProblem.ENDED.name, now) }
            unfinished.lastOrNull()?.takeIf { user.restores().claim(it.id, it.state, owner, now) == 1 }
        }

    private suspend fun run(
        operation: OperationRow,
        seen: Int,
    ) {
        told.value = RestoreProgress(OperationState.RUNNING)
        try {
            val state = data.databases.requireUser { it.restores().state(operation.id) }
            if (state == null) throw Halt(RestoreProblem.FILE_BROKEN)
            clearOwnDrafts(state)
            val source = sourceOf(state)
            val settings =
                Scratch.open(host.driver, File(host.folder, RUN_FILE)).use { scratch ->
                    RestoreRun(phone, data, host, report(seen)).run(state, source, scratch)
                }
            // Marked done first: after an end between the two, removal stays suspended.
            val unsaved = OWED_PROBLEM.takeUnless { settings.isSaved }
            if (leave(operation.id, OperationState.DONE, unsaved)) liftHold(settings.limit)
        } catch (halted: Halt) {
            leave(operation.id, halted.state, halted.problem)
        } catch (refused: BackupFileException) {
            val problem = problemOf(refused.problem)
            leave(operation.id, Halt(problem).state, problem)
        } catch (ignored: StoreSilent) {
            val isReady = phone.access.isReady()
            val problem = if (isReady) RestoreProblem.STORE_UNREADABLE else RestoreProblem.NO_ROLE
            leave(operation.id, OperationState.PAUSED, problem)
        } catch (ignored: DatabaseUnavailable) {
            leave(operation.id, OperationState.PAUSED, RestoreProblem.DATA_UNAVAILABLE)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            // It waits rather than being run into again at every start. The message may quote content.
            @Suppress("TooGenericExceptionCaught", "SwallowedException") failed: Exception,
        ) {
            leave(operation.id, OperationState.PAUSED, unexpected())
        }
    }

    // [limit] is the file's, where it was saved. One the person confirmed since the restore began is theirs, and
    // lifts the hold only while it is still the one set.
    private suspend fun liftHold(limit: BinLimit?) {
        // Settings that cannot be read match no confirmation, and the hold stays.
        val set =
            data.settings.settings
                .catch { }
                .firstOrNull()
                ?.binLimit
        data.phoneState.update { phone ->
            when (phone.confirmedBinLimit) {
                null -> limit?.let { phone.copy(restoreSuspendsPurge = false, confirmedBinLimit = it) } ?: phone
                set -> phone.copy(restoreSuspendsPurge = false)
                else -> phone
            }
        }
    }

    private fun unexpected() = if (phone.hasRoom()) RestoreProblem.DATA_UNAVAILABLE else RestoreProblem.STORAGE_FULL

    // Left by a run that ended in the middle of a picture. This one's must be gone before it writes another id.
    private suspend fun clearOwnDrafts(state: RestoreStateRow) {
        deleteDrafts(data.databases.requireUser { it.restores().all() })
        if (!phone.access.isReady()) throw Halt(RestoreProblem.NO_ROLE)
        val left = data.databases.requireUser { it.restores().state(state.operationId)?.writingTrId }
        if (left != null) throw Halt(RestoreProblem.STORE_UNREADABLE)
    }

    private suspend fun deleteDrafts(states: List<RestoreStateRow>) {
        states.forEach { state ->
            val trId = state.writingTrId ?: return@forEach
            if (phone.adding.removeDraft(trId)) {
                data.databases.requireUser { it.restores().setWriting(state.operationId, null, null) }
            }
        }
    }

    private suspend fun leave(
        id: Long,
        state: OperationState,
        problem: RestoreProblem?,
    ): Boolean {
        val now = phone.clock.nowMs()
        val left = data.databases.user { it.restores().leaveRunning(id, owner, state, problem?.name, now) }
        told.update { it.with(state = state, problem = problem) }
        if (left == 1 && problem == RestoreProblem.STORAGE_FULL) waitForRoom(id)
        return left == 1
    }

    // Asked at every such pause, and a pending one stays as it is. The waits that ended are counted in user.db, so
    // that ending the app does not start the count again.
    private suspend fun waitForRoom(id: Long) {
        data.databases.user { user ->
            val waits = user.sends().operation(id)?.attempts ?: return@user
            if (waits < MOST_ROOM_WAITS) host.waitForRoom(waits)
        }
    }

    private fun report(seen: Int) =
        object : RunReport {
            override fun isStopped() = stops.get() != seen

            override fun counted(
                counted: Counted,
                merged: Merged,
                blockedSenders: Int,
            ) {
                told.update {
                    RestoreProgress(
                        OperationState.RUNNING,
                        added = counted.added,
                        toAdd = counted.toAdd,
                        alreadyHere = counted.alreadyHere,
                        skipped = counted.skipped,
                        blockedSenders = blockedSenders,
                        choicesSkipped = merged.unknown,
                    )
                }
            }

            override fun unknownChoices(count: Int) {
                told.update { it.with(choicesSkipped = it.choicesSkipped + count) }
            }

            override fun added(
                added: Int,
                refused: Int,
            ) {
                told.update { it.with(added = added, refused = refused) }
            }
        }
}

private fun RestoreProgress.with(
    state: OperationState? = this.state,
    problem: RestoreProblem? = this.problem,
    added: Int = this.added,
    refused: Int = this.refused,
    choicesSkipped: Int = this.choicesSkipped,
) = RestoreProgress(state, problem, added, skipped, toAdd, blockedSenders, choicesSkipped, alreadyHere, refused)
