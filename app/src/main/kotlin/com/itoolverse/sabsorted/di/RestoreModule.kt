package com.itoolverse.sabsorted.di

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.net.toUri
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.work.WorkManager
import com.itoolverse.sabsorted.backup.Locks
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.KeystoreKeyWrapper
import com.itoolverse.sabsorted.backup.restore.BackupFinder
import com.itoolverse.sabsorted.backup.restore.RESTORE_ROOM_WORK
import com.itoolverse.sabsorted.backup.restore.RestoreData
import com.itoolverse.sabsorted.backup.restore.RestoreEngine
import com.itoolverse.sabsorted.backup.restore.RestoreFiles
import com.itoolverse.sabsorted.backup.restore.RestoreHost
import com.itoolverse.sabsorted.backup.restore.RestorePhone
import com.itoolverse.sabsorted.backup.restore.Restores
import com.itoolverse.sabsorted.backup.restore.StoredRestoreFiles
import com.itoolverse.sabsorted.backup.restore.scheduleRestore
import com.itoolverse.sabsorted.backup.restore.scheduleRestoreWhenRoom
import com.itoolverse.sabsorted.backup.restore.startRestore
import com.itoolverse.sabsorted.backup.run.BackupPlaces
import com.itoolverse.sabsorted.backup.run.BackupRunner
import com.itoolverse.sabsorted.backup.xml.XmlSource
import com.itoolverse.sabsorted.backup.xml.asXmlKeeps
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.store.AddingStore
import com.itoolverse.sabsorted.data.store.AndroidAddingStore
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.sync.LightPass
import com.itoolverse.sabsorted.data.sync.ManagedWork
import com.itoolverse.sabsorted.data.sync.MessageWriter
import com.itoolverse.sabsorted.data.sync.Rebuild
import com.itoolverse.sabsorted.data.sync.UniqueWork
import com.itoolverse.sabsorted.data.sync.UnmatchedNotes
import com.itoolverse.sabsorted.messaging.alert.SnapshotKeeper
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.io.FileNotFoundException
import java.util.Optional
import javax.inject.Singleton

// Nothing of it is a message that is not in the chosen file as well. Cleared at each start.
private fun workFolder(context: Context) = File(context.noBackupFilesDir, "restore").apply { mkdirs() }

/** Clears what a restore left, and goes on with one that is not finished. */
class RestoreStart(
    private val engine: RestoreEngine,
    private val work: UniqueWork,
) {
    suspend fun run() {
        startRestore(engine, work)
    }
}

/** Restoring a backup and importing an XML file. One engine in the process, as it holds the key of a run. */
@Module
@InstallIn(SingletonComponent::class)
object RestoreModule {
    @Provides
    @Singleton
    fun addingStore(
        @ApplicationContext context: Context,
        phone: AndroidPhoneFacts,
        wrapper: Optional<PartsWrapper>,
    ): AddingStore = wrapper.around<AddingStore>(AndroidAddingStore(context, phone))

    @Provides
    @Singleton
    fun restoreFiles(
        @ApplicationContext context: Context,
    ): RestoreFiles =
        StoredRestoreFiles(
            reader = BackupReader(),
            wrapper = KeystoreKeyWrapper(prefix = "restore_wrap"),
            stream = { uri ->
                context.contentResolver.openInputStream(uri.toUri()) ?: throw FileNotFoundException()
            },
            xml = { open -> XmlSource(open, workFolder(context)) },
        )

    // Room that Android could only make by clearing caches is not counted on: a restore waits rather than fill
    // the phone.
    @SuppressLint("UsableSpace")
    @Provides
    @Singleton
    fun restorePhone(
        @ApplicationContext context: Context,
        store: MessageStore,
        adding: AddingStore,
        phone: AndroidPhoneFacts,
        numbers: KnownNumbers,
    ) = RestorePhone(
        store = store,
        adding = adding,
        access = phone,
        clock = phone,
        formatter = phone,
        ownNumbers = numbers::now,
        freeBytes = { context.noBackupFilesDir.usableSpace },
    )

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What a restore reads and writes.
    fun restoreData(
        databases: DatabaseAccess,
        writer: MessageWriter,
        rebuild: Rebuild,
        lock: WriterLock,
        catchUp: CatchUp,
        pass: LightPass,
        store: MessageStore,
        phone: AndroidPhoneFacts,
        numbers: KnownNumbers,
        phoneState: PhoneStateRepository,
        settings: SettingsRepository,
    ) = RestoreData(
        databases = databases,
        writer = writer,
        rebuild = rebuild::run,
        lock = lock,
        catchUp = catchUp,
        lightPass = pass::run,
        unmatched = { UnmatchedNotes(store, databases, writer, phone, numbers::now).tryAgain() },
        phoneState = phoneState,
        settings = settings,
    )

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What the engine is made of.
    fun restoreEngine(
        @ApplicationContext context: Context,
        phone: RestorePhone,
        data: RestoreData,
        files: RestoreFiles,
        locks: Locks,
        runner: Lazy<BackupRunner>,
        keeper: Lazy<SnapshotKeeper>,
    ): RestoreEngine {
        val work = ManagedWork { WorkManager.getInstance(context) }
        val host =
            RestoreHost(
                files = files,
                locks = locks,
                folder = workFolder(context),
                driver = BundledSQLiteDriver(),
                xmlKeeps = ::asXmlKeeps,
                schedule = { scheduleRestore(work) },
                // One that starts afterwards sees the restore and waits.
                withBackupStopped = { work -> runner.get().stopFor(work) },
                waitForRoom = { scheduleRestoreWhenRoom(work, it) },
                dropRoomWait = { work.cancel(RESTORE_ROOM_WORK) },
                refreshAlerts = { keeper.get().refresh() },
            )
        return RestoreEngine(phone, data, host)
    }

    @Provides
    fun backupFinder(
        places: BackupPlaces,
        databases: DatabaseAccess,
    ) = BackupFinder(places, Dispatchers.IO, { databases.user { it.backups().all() }.orEmpty() })

    @Provides
    fun restores(engine: RestoreEngine): Restores = engine

    @Provides
    fun restoreStart(
        @ApplicationContext context: Context,
        engine: RestoreEngine,
    ) = RestoreStart(engine, ManagedWork { WorkManager.getInstance(context) })
}
