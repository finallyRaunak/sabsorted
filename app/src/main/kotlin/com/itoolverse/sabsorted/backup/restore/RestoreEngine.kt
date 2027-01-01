// The life of a restore as an operation in user.db: agreed to, run, waiting, done or failed. Whatever ends the
// process, the operation tells the next one what to do.

package com.itoolverse.sabsorted.backup.restore

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupKey
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.RecordSource
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.data.user.RestoreStateRow
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.random.Random

private const val LOOK_FILE = "look.db"
private const val RUN_FILE = "restore.db"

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

    @Volatile private var isStopped = false

    // For a phone that cannot keep a key: until the process ends.
    private var heldKey: Pair<Long, BackupKey>? = null

    override suspend fun look(
        source: FileToRestore,
        unlock: Unlock,
    ): Looked =
        withContext(dispatcher) {
            try {
                counted(source, unlock)
            } catch (refused: BackupFileException) {
                Looked.Refused(refused.problem)
            } catch (halted: Halt) {
                Looked.Unable(halted.problem)
            } catch (ignored: StoreSilent) {
                val isReady = phone.access.isReady()
                Looked.Unable(if (isReady) RestoreProblem.STORE_UNREADABLE else RestoreProblem.NO_ROLE)
            } finally {
                Scratch.delete(File(host.folder, LOOK_FILE))
                host.files.forget(unlock)
            }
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
                RestoreCounts(pairing.inFile(), pairing.onPhone(), pairing.toAdd(), gone.skipped, gone.leftOutParts)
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
                suspendRemoval(withSettings && !messagesOnly) &&
                    // So that the key is not taken for a leftover before it is written down.
                    host.locks.restore.withLock { written(ready, withSettings, messagesOnly) }
            }
        if (isBegun) {
            host.stopBackup()
            host.schedule()
        }
        return isBegun
    }

    // Without the file's settings the bin's limit is the phone's own, over messages it did not see arrive.
    private suspend fun suspendRemoval(bringsSettings: Boolean): Boolean =
        bringsSettings || data.phoneState.update { it.copy(purgeSuspended = true, confirmedBinLimit = null) }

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

    /** Deletes the working files that a process that ended left behind, unless they are in use. */
    suspend fun clearLeftovers() {
        Scratch.delete(File(host.folder, LOOK_FILE))
        if (host.locks.restore.tryLock()) {
            try {
                Scratch.delete(File(host.folder, RUN_FILE))
                dropKeys()
            } finally {
                host.locks.restore.unlock()
            }
        }
    }

    // A run hears of it between two messages; its lock is then free.
    private suspend fun endAll() {
        isStopped = true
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
            val kept =
                user
                    .restores()
                    .all()
                    .lastOrNull { it.operationId in unfinished }
                    ?.wrappedKey
            if (unfinished.isEmpty()) heldKey = null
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
            } ?: return false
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

    override suspend fun isUnfinished(): Boolean =
        data.databases.user { it.restores().unfinished().isNotEmpty() } != false

    override suspend fun goOn() =
        withContext(dispatcher) {
            host.locks.restore.withLock {
                isStopped = false
                claimed()?.let { run(it) }
                dropKeys()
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

    private suspend fun run(operation: OperationRow) {
        told.value = RestoreProgress(OperationState.RUNNING)
        try {
            val state = data.databases.requireUser { it.restores().state(operation.id) }
            if (state == null) throw Halt(RestoreProblem.FILE_BROKEN)
            // Left by a run that ended in the middle of a picture: only our own drafts, by their own ids.
            deleteDrafts(data.databases.requireUser { it.restores().all() })
            if (!phone.access.isReady()) throw Halt(RestoreProblem.NO_ROLE)
            val source = sourceOf(state)
            Scratch.open(host.driver, File(host.folder, RUN_FILE)).use { scratch ->
                RestoreRun(phone, data, host, report(state)).run(state, source, scratch)
            }
            leave(operation.id, OperationState.DONE, null)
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
        }
    }

    private suspend fun deleteDrafts(states: List<RestoreStateRow>) {
        states.forEach { state ->
            val trId = state.writingTrId ?: return@forEach
            // Without an answer the state goes on naming it, for a later run.
            val rows = (phone.adding.rowsWith(trId) as? StoreAnswer.Rows)?.value ?: return@forEach
            // A message that reached its box is whole, and stays.
            val isGone = rows.filter { it.isDraft }.all { phone.adding.deleteDraft(it.id, trId) }
            if (isGone) data.databases.requireUser { it.restores().setWriting(state.operationId, null, null) }
        }
    }

    private suspend fun leave(
        id: Long,
        state: OperationState,
        problem: RestoreProblem?,
    ) {
        data.databases.user { it.restores().leaveRunning(id, owner, state, problem?.name, phone.clock.nowMs()) }
        told.update { it.with(state = state, problem = problem) }
    }

    private fun report(state: RestoreStateRow) =
        object : RunReport {
            override fun isStopped() = isStopped

            override fun counted(
                toAdd: Int,
                merged: Merged,
            ) {
                told.update {
                    RestoreProgress(
                        OperationState.RUNNING,
                        added = state.added,
                        toAdd = state.added + toAdd,
                        blocksNotTaken = merged.blocksNotTaken,
                        choicesSkipped = merged.unknown,
                    )
                }
            }

            override fun unknownChoices(count: Int) {
                told.update { it.with(choicesSkipped = it.choicesSkipped + count) }
            }

            override fun added(
                added: Int,
                skipped: Int,
            ) {
                told.update { it.with(added = state.added + added, skipped = skipped) }
            }
        }
}

private fun RestoreProgress.with(
    state: OperationState? = this.state,
    problem: RestoreProblem? = this.problem,
    added: Int = this.added,
    skipped: Int = this.skipped,
    choicesSkipped: Int = this.choicesSkipped,
) = RestoreProgress(state, problem, added, skipped, toAdd, blocksNotTaken, choicesSkipped)
