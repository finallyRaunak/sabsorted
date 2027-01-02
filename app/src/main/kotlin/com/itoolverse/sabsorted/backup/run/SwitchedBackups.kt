// Turning backup on and off, its passphrase and folder, and what the Backup page is told.

package com.itoolverse.sabsorted.backup.run

import android.net.Uri
import com.itoolverse.sabsorted.backup.file.Argon2Settings
import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupKey
import com.itoolverse.sabsorted.backup.file.KeyFile
import com.itoolverse.sabsorted.backup.file.KeyMaker
import com.itoolverse.sabsorted.backup.file.KeyState
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.file.checkPassphrase
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.user.BackupFileRow
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.SecureRandom

private const val SALT_BYTES = 16

@Suppress("LongParameterList", "TooManyFunctions") // One for each thing asked of backups.
class SwitchedBackups(
    private val runner: StepBackupRunner,
    private val parts: RunnerParts,
    private val keys: KeyMaker,
    private val phone: PhoneStateRepository,
    private val jobs: BackupScheduler,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) : Backups {
    private val settings: SettingsRepository = parts.settings
    private val keyFile: KeyFile = parts.keyFile

    private val firstOn = runner.firstOn
    private val switching = firstOn.switching

    // The wait for the first import, of which there is one.
    private var waiting: Job? = null

    override val status: Flow<BackupStatus> =
        combine(
            combine(records(), operation(), settings.settings, ::Triple),
            parts.notes.counts,
            runner.isRunning,
            firstOn.keyChanges,
            firstOn.isNothingReset,
        ) { (records, operation, settings), counts, isRunning, _, isNothingReset ->
            val status = statusOf(records, operation, settings, counts, isRunning)
            val isToCome = status.key == KeyState.NEVER_ON && settings.weeklyBackup && isNothingReset
            status.copy(willTurnOn = isToCome)
        }.onStart { lookBeside() }
            .flowOn(dispatcher)

    // Beside the flow: a folder that is slow to answer, or never does, holds nothing back.
    private fun lookBeside() {
        scope.launch { withContext(dispatcher) { runner.lookForGone() } }
    }

    private fun records() = parts.databases.observeUser { it.backups().observeAll() }

    private fun operation() = parts.databases.observeUser { it.backups().observeOperation() }

    @Suppress("LongParameterList") // What a status is made of.
    private fun statusOf(
        records: List<BackupFileRow>?,
        operation: OperationRow?,
        settings: AppSettings,
        counts: RunCounts,
        isRunning: Boolean,
    ): BackupStatus {
        val key = keyFile.state()
        val isOn = key != KeyState.NEVER_ON && settings.weeklyBackup
        val good = records.orEmpty().lastOrNull { it.verifiedAt != null }
        val now = parts.clock.nowMs()
        // One that waits beside a restore says why too.
        // A done one has a word too when it found nothing to back up.
        val stuck =
            operation?.takeIf {
                it.state != OperationState.RUNNING && (it.state != OperationState.DONE || it.errorCode != null)
            }
        val problem = stuck?.errorCode?.let { code -> BackupProblem.entries.firstOrNull { it.name == code } }
        val state =
            when {
                isRunning -> BackupState.RUNNING
                !isOn -> BackupState.OFF
                stuck?.state == OperationState.PAUSED -> BackupState.PAUSED
                stuck?.state == OperationState.FAILED -> BackupState.FAILED
                else -> BackupState.IDLE
            }
        val since = good?.verifiedAt ?: operation?.createdAt
        return BackupStatus(
            state = state,
            isOn = isOn,
            key = key,
            lastGoodAt = good?.verifiedAt,
            lastGoodProtected = good?.isProtected,
            problem = problem,
            bytesNeeded = counts.bytesNeeded,
            bytesFree = counts.bytesFree,
            leftOutParts = good?.leftOutParts,
            notDownloaded = good?.notDownloaded,
            notSaved = good?.notSaved,
            needsAnswer = records.orEmpty().any { it.needsAnswer },
            overdueSince =
                since?.takeIf { isOn && problem != BackupProblem.NOTHING_TO_BACK_UP && isOverdue(it, now) },
            unreadable = good?.unreadable,
            isFileUnconfirmed = counts.isFileUnconfirmed,
            tooLong = good?.tooLong,
            choicesLeftOut = good?.choicesLeftOut,
        )
    }

    override suspend fun atStart() {
        val isLeft = runner.cleanUp()
        jobs.schedule()
        if (isLeft) jobs.again()
        turnOnWhenImported()
    }

    // In the app's own scope: a start waits for no import, and nothing of a message waits for this.
    @Synchronized
    private fun turnOnWhenImported() {
        if (waiting?.isActive == true) return
        waiting =
            scope.launch(dispatcher) {
                if (!firstOn.isWanted()) return@launch
                firstOn.awaitImport()
                // As the daily look, so that it keeps to the switch and tells what an automatic run tells.
                if (firstOn.turnOn()) runner.run(RunReason.OVERDUE)
            }
    }

    override suspend fun turnOn(): Boolean =
        switching.withLock {
            // Only a phone that never had backup gets a key file here: a lost or set passphrase stays.
            val isKeyed =
                withContext(dispatcher) {
                    keyFile.state() != KeyState.NEVER_ON || keyFile.write(Protection.None)
                }
            if (!isKeyed) return@withLock false
            val isSaved = settings.update { it.copy(weeklyBackup = true) }
            firstOn.keyChanged()
            jobs.schedule()
            runner.changed()
            backUpForChange()
            isSaved
        }

    override suspend fun turnOff(): Boolean =
        switching.withLock {
            val isSaved = settings.update { it.copy(weeklyBackup = false) }
            if (isSaved) {
                runner.switchedOff()
                parts.alerts.off()
            }
            isSaved
        }

    private fun backUpForChange() {
        scope.launch { runner.runForChange() }
    }

    override suspend fun setPassphrase(
        typed: CharArray,
        hint: String?,
    ): Boolean =
        try {
            val kept = hint?.ifBlank { null }
            // Checked before anything is derived.
            val isFine = checkPassphrase(typed, typed, kept) == null && keys.canDerive
            val key = if (isFine) derived(typed) else null
            key != null && write(Protection.Passphrase(key, kept))
        } finally {
            typed.fill('\u0000')
        }

    private suspend fun derived(typed: CharArray): BackupKey? =
        withContext(work) {
            val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
            try {
                keys.derive(typed, salt, Argon2Settings.DEFAULT)
            } catch (ignored: BackupFileException) {
                null
            }
        }

    override suspend fun removePassphrase(): Boolean =
        withContext(dispatcher) {
            when (keyFile.state()) {
                KeyState.NEVER_ON -> false
                KeyState.OPEN -> true
                KeyState.PROTECTED, KeyState.LOST -> null
            }
        } ?: write(Protection.None)

    // A running backup ends with the set it began with, so it is stopped and a new one made. The switch is held
    // only once the run has ended, so that turning off never waits for a run.
    private suspend fun write(protection: Protection): Boolean {
        val isWritten =
            runner.stopFor {
                switching.withLock {
                    withContext(dispatcher) { keyFile.write(protection) }.also { if (it) runner.changed() }
                }
            }
        if (isWritten) {
            firstOn.keyChanged()
            jobs.schedule()
            backUpForChange()
        }
        return isWritten
    }

    override suspend fun useFolder(tree: Uri): Boolean = useFolder(tree.toString())

    internal suspend fun useFolder(tree: String): Boolean {
        val isUsed =
            withContext(dispatcher) { parts.places.useFolder(tree) } &&
                phone.update { it.copy(backupFolder = tree) }
        if (isUsed) {
            runner.folderMoved()
            if (withContext(dispatcher) { keyFile.state() } != KeyState.NEVER_ON) backUpForChange()
        }
        return isUsed
    }

    // In the app's own scope and no job, so that no job's time limit ends it while the app is open.
    override fun backUpNow() {
        scope.launch { runner.run(RunReason.ASKED) }
    }

    override suspend fun answerDrop(keepOld: Boolean) {
        runner.stopFor {
            withContext(dispatcher) {
                runner.rotation.answer(keepOld)
                parts.alerts.answered()
            }
        }
    }
}
