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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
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
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) : Backups {
    private val settings: SettingsRepository = parts.settings
    private val keyFile: KeyFile = parts.keyFile

    /** The key file tells of no change by itself. */
    private val keyChanges = MutableStateFlow(0)

    override val status: Flow<BackupStatus> =
        combine(
            combine(records(), operation(), settings.settings, ::Triple),
            parts.notes.counts,
            runner.isRunning,
            keyChanges,
        ) { (records, operation, settings), counts, isRunning, _ ->
            statusOf(records, operation, settings, counts, isRunning)
        }.flowOn(dispatcher)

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
        val stuck = operation?.takeIf { it.state != OperationState.DONE && it.state != OperationState.RUNNING }
        val state =
            when {
                isRunning -> BackupState.RUNNING
                stuck?.state == OperationState.PAUSED -> BackupState.PAUSED
                stuck?.state == OperationState.FAILED -> BackupState.FAILED
                isOn -> BackupState.IDLE
                else -> BackupState.OFF
            }
        val since = good?.verifiedAt ?: operation?.createdAt
        return BackupStatus(
            state = state,
            isOn = isOn,
            key = key,
            lastGoodAt = good?.verifiedAt,
            lastGoodProtected = good?.isProtected,
            problem = stuck?.errorCode?.let { code -> BackupProblem.entries.firstOrNull { it.name == code } },
            bytesNeeded = counts.bytesNeeded,
            bytesFree = counts.bytesFree,
            leftOutParts = counts.leftOutParts,
            notDownloaded = counts.notDownloaded,
            notSaved = counts.notSaved,
            needsAnswer = records.orEmpty().any { it.needsAnswer },
            overdueSince = since?.takeIf { isOn && isOverdue(it, now) },
        )
    }

    override suspend fun turnOn(): Boolean =
        withContext(dispatcher) {
            // Only a phone that never had backup gets a key file here: a lost or set passphrase stays.
            val isNew = keyFile.state() == KeyState.NEVER_ON
            if (isNew && !keyFile.write(Protection.None)) return@withContext false
            val isSaved = settings.update { it.copy(weeklyBackup = true) }
            keyChanges.update { it + 1 }
            jobs.schedule()
            isSaved
        }

    override suspend fun turnOff(): Boolean = settings.update { it.copy(weeklyBackup = false) }

    override suspend fun setPassphrase(
        typed: CharArray,
        hint: String?,
    ): Boolean =
        try {
            val kept = hint?.ifBlank { null }
            // Checked before anything is derived.
            val isFine = checkPassphrase(typed, typed, kept) == null && keys.canDerive
            val key = if (isFine) derived(typed) else null
            key != null && change(Protection.Passphrase(key, kept))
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
        when (withContext(dispatcher) { keyFile.state() }) {
            KeyState.NEVER_ON -> false
            KeyState.OPEN -> true
            KeyState.PROTECTED, KeyState.LOST -> change(Protection.None)
        }

    // A running backup ends with the set it began with, so it is stopped and a new one made.
    private suspend fun change(protection: Protection): Boolean {
        val isWritten = runner.stopFor { withContext(dispatcher) { keyFile.write(protection) } }
        if (isWritten) {
            keyChanges.update { it + 1 }
            jobs.schedule()
            jobs.now(afterRunning = true)
        }
        return isWritten
    }

    override suspend fun useFolder(tree: Uri): Boolean = useFolder(tree.toString())

    internal suspend fun useFolder(tree: String): Boolean {
        val isUsed =
            runner.stopFor {
                withContext(dispatcher) { parts.places.useFolder(tree) } &&
                    phone.update { it.copy(backupFolder = tree) }
            }
        if (isUsed && withContext(dispatcher) { keyFile.state() } != KeyState.NEVER_ON) jobs.now(afterRunning = true)
        return isUsed
    }

    override fun backUpNow() = jobs.now(afterRunning = false)

    override suspend fun answerDrop(keepOld: Boolean) {
        runner.stopFor {
            withContext(dispatcher) {
                runner.rotation.answer(keepOld)
                parts.alerts.answered()
            }
        }
    }
}
