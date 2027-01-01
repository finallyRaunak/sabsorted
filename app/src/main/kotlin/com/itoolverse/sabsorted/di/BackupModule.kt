package com.itoolverse.sabsorted.di

import android.content.Context
import androidx.work.WorkManager
import com.itoolverse.sabsorted.backup.Locks
import com.itoolverse.sabsorted.backup.PhoneContent
import com.itoolverse.sabsorted.backup.PhoneExportContent
import com.itoolverse.sabsorted.backup.StoredUnsentStates
import com.itoolverse.sabsorted.backup.UnsentStates
import com.itoolverse.sabsorted.backup.file.Argon2KeyMaker
import com.itoolverse.sabsorted.backup.file.FileKeyFile
import com.itoolverse.sabsorted.backup.file.KeyFile
import com.itoolverse.sabsorted.backup.file.KeystoreKeyWrapper
import com.itoolverse.sabsorted.backup.run.AndroidBackupPlaces
import com.itoolverse.sabsorted.backup.run.BackupAlerts
import com.itoolverse.sabsorted.backup.run.BackupPlaces
import com.itoolverse.sabsorted.backup.run.BackupRunner
import com.itoolverse.sabsorted.backup.run.Backups
import com.itoolverse.sabsorted.backup.run.FileBackupNotes
import com.itoolverse.sabsorted.backup.run.RunnerParts
import com.itoolverse.sabsorted.backup.run.StepBackupRunner
import com.itoolverse.sabsorted.backup.run.SwitchedBackups
import com.itoolverse.sabsorted.backup.run.WorkBackupScheduler
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.store.AndroidContentStore
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.ContentStore
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.hand.ProcessEnd
import com.itoolverse.sabsorted.messaging.receive.HeldFiles
import com.itoolverse.sabsorted.removal.MessageRemoval
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Optional
import javax.inject.Singleton

/** Making backups. One of each in the process: two runners, or two sets of locks, would not see each other. */
@Module
@InstallIn(SingletonComponent::class)
@Suppress("TooManyFunctions") // One for each part.
object BackupModule {
    @Provides
    @Singleton
    fun locks() = Locks()

    @Provides
    @Singleton
    fun keyFile(
        @ApplicationContext context: Context,
    ): KeyFile = FileKeyFile(File(context.noBackupFilesDir, "backup_key"), KeystoreKeyWrapper())

    @Provides
    @Singleton
    fun contentStore(
        @ApplicationContext context: Context,
        phone: AndroidPhoneFacts,
        wrapper: Optional<PartsWrapper>,
    ): ContentStore = wrapper.around<ContentStore>(AndroidContentStore(context, phone))

    @Provides
    @Singleton
    fun unsentStates(databases: DatabaseAccess): UnsentStates = StoredUnsentStates(databases)

    @Provides
    @Singleton
    fun places(
        @ApplicationContext context: Context,
        phone: PhoneStateRepository,
        wrapper: Optional<PartsWrapper>,
    ): BackupPlaces =
        wrapper.around<BackupPlaces>(
            // Asked on the threads of a run only.
            AndroidBackupPlaces(context) { runBlocking { phone.state.first().backupFolder } },
        )

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What a run reads and writes.
    fun runnerParts(
        @ApplicationContext context: Context,
        databases: DatabaseAccess,
        store: MessageStore,
        content: ContentStore,
        unsent: UnsentStates,
        numbers: KnownNumbers,
        places: BackupPlaces,
        keyFile: KeyFile,
        phone: AndroidPhoneFacts,
        settings: SettingsRepository,
        state: PhoneStateRepository,
        alerts: Lazy<MessageAlerts>,
        locks: Locks,
        end: ProcessEnd,
        held: Lazy<HeldFiles>,
    ) = RunnerParts(
        databases = databases,
        content =
            PhoneContent(store, content, unsent, numbers::now, File(context.noBackupFilesDir, "backup_spool")),
        places = places,
        keyFile = keyFile,
        access = phone,
        settings = settings,
        notes = FileBackupNotes(File(context.noBackupFilesDir, "backup_notes")),
        alerts = BackupAlerts(alerts::get, state),
        locks = locks,
        clock = phone,
        appVersion = end.appVersion.toString(),
        notSaved = { held.get().list().count { !it.isStored } },
    )

    @Provides
    @Singleton
    fun stepRunner(parts: RunnerParts) = StepBackupRunner(parts)

    @Provides
    fun runner(runner: StepBackupRunner): BackupRunner = runner

    @Provides
    @Singleton
    fun backups(
        @ApplicationContext context: Context,
        runner: StepBackupRunner,
        parts: RunnerParts,
        state: PhoneStateRepository,
        app: CoroutineScope,
    ): Backups =
        SwitchedBackups(
            runner = runner,
            parts = parts,
            keys = Argon2KeyMaker(),
            phone = state,
            jobs = WorkBackupScheduler { WorkManager.getInstance(context) },
            // What fails unforeseen ends its own work, not the process, and is not told: it may quote a message.
            scope = app + CoroutineExceptionHandler { _, _ -> },
        )

    @Provides
    @Singleton
    fun longWork(
        app: CoroutineScope,
        removal: Lazy<MessageRemoval>,
        restore: Lazy<RestoreStart>,
        backups: Lazy<Backups>,
    ) = LongWork(app, removal, restore, backups)

    // Not one for all: it tells of its own last export.
    @Provides
    fun exportContent(
        @ApplicationContext context: Context,
        store: MessageStore,
        content: ContentStore,
        unsent: UnsentStates,
        numbers: KnownNumbers,
    ) = PhoneExportContent(store, content, unsent, numbers::now, File(context.noBackupFilesDir, "export_spool"))
}
