package com.itoolverse.sabsorted.di

import android.content.Context
import androidx.work.WorkManager
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.DatabaseKeeper
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.DecisionLock
import com.itoolverse.sabsorted.data.decisions.DecisionWriter
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.repository.DecisionRepository
import com.itoolverse.sabsorted.data.repository.ImportController
import com.itoolverse.sabsorted.data.repository.MessageRepository
import com.itoolverse.sabsorted.data.repository.SearchRepository
import com.itoolverse.sabsorted.data.repository.StoredDecisionRepository
import com.itoolverse.sabsorted.data.repository.StoredMessageRepository
import com.itoolverse.sabsorted.data.repository.StoredSearchRepository
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.PhoneStateStore
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.settings.SettingsStore
import com.itoolverse.sabsorted.data.store.AndroidMessageStore
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.FirstImport
import com.itoolverse.sabsorted.data.sync.ManagedWork
import com.itoolverse.sabsorted.data.sync.MessageSorting
import com.itoolverse.sabsorted.data.sync.MessageWriter
import com.itoolverse.sabsorted.data.sync.Rebuild
import com.itoolverse.sabsorted.data.sync.SenderFactsReader
import com.itoolverse.sabsorted.data.sync.WorkImportController
import com.itoolverse.sabsorted.messaging.alert.SnapshotDecisionHook
import com.itoolverse.sabsorted.messaging.alert.SnapshotKeeper
import com.itoolverse.sabsorted.messaging.alert.SnapshotRefresh
import com.itoolverse.sabsorted.messaging.alert.SnapshottedSettings
import com.itoolverse.sabsorted.messaging.receive.AfterSync
import com.itoolverse.sabsorted.messaging.receive.AlertFloor
import com.itoolverse.sabsorted.messaging.receive.syncCodeRing
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Singleton

private fun damagedFolder(context: Context) = File(context.filesDir, "damaged")

// DataStore asks for this ending.
private fun preferences(
    context: Context,
    name: String,
) = File(context.filesDir, "datastore/$name.preferences_pb")

/**
 * The databases, the phone's side, sorting and the repositories. One of each in the process: several hold a
 * lock, a cache or an open file that must not be there twice. Nothing is opened before it is first used.
 */
@Module
@InstallIn(SingletonComponent::class)
@Suppress("TooManyFunctions") // One for each part.
object DataModule {
    /** For work that goes on when a screen is closed. */
    @Provides
    @Singleton
    fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    fun phoneFacts(
        @ApplicationContext context: Context,
    ) = AndroidPhoneFacts(context)

    @Provides
    @Singleton
    fun phoneState(
        @ApplicationContext context: Context,
        refresh: SnapshotRefresh,
    ): PhoneStateRepository =
        PhoneStateStore(preferences(context, "phone_state"), damagedFolder(context), onAlertsChanged = refresh)

    @Provides
    @Singleton
    fun settings(
        @ApplicationContext context: Context,
        phoneState: PhoneStateRepository,
        refresh: SnapshotRefresh,
    ) = SettingsStore(preferences(context, "settings"), damagedFolder(context), phoneState, onReset = refresh)

    /** For everyone but the keeper of the alerts' file: what is changed through it reaches that file at once. */
    @Provides
    @Singleton
    fun snapshottedSettings(
        store: SettingsStore,
        keeper: Lazy<SnapshotKeeper>,
    ): SettingsRepository = SnapshottedSettings(store, keeper::get)

    @Provides
    @Singleton
    fun snapshotRefresh(
        app: CoroutineScope,
        keeper: Lazy<SnapshotKeeper>,
    ) = SnapshotRefresh(app, keeper::get)

    @Provides
    @Singleton
    fun databases(
        @ApplicationContext context: Context,
        phoneState: PhoneStateRepository,
        refresh: SnapshotRefresh,
    ): DatabaseAccess {
        val folder = checkNotNull(context.getDatabasePath("user.db").parentFile)
        return DatabaseKeeper(folder, damagedFolder(context), phoneState, onReplaced = refresh)
    }

    @Provides
    @Singleton
    fun store(
        @ApplicationContext context: Context,
        phone: AndroidPhoneFacts,
    ): MessageStore = AndroidMessageStore(context, phone)

    @Provides
    @Singleton
    fun knownNumbers(phoneState: PhoneStateRepository) = KnownNumbers(phoneState)

    @Provides
    @Singleton
    fun writerLock() = WriterLock()

    @Provides
    @Singleton
    fun countries(
        phoneState: PhoneStateRepository,
        phone: AndroidPhoneFacts,
    ) = Countries(phoneState, phone)

    @Provides
    @Singleton
    fun catchUp(
        databases: DatabaseAccess,
        lock: WriterLock,
        phone: AndroidPhoneFacts,
    ) = CatchUp(databases, lock, phone, phone)

    @Provides
    @Singleton
    fun decisionLock() = DecisionLock()

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What the writer needs.
    fun decisionWriter(
        databases: DatabaseAccess,
        store: MessageStore,
        countries: Countries,
        phone: AndroidPhoneFacts,
        numbers: KnownNumbers,
        lock: DecisionLock,
    ) = DecisionWriter(databases, store, countries, phone, numbers::now, phone, lock)

    @Provides
    @Singleton
    fun sorting(
        store: MessageStore,
        countries: Countries,
        phone: AndroidPhoneFacts,
        numbers: KnownNumbers,
    ) = MessageSorting(SenderFactsReader(phone, store, phone, numbers::now), countries, numbers::now, phone)

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What the writer needs.
    fun messageWriter(
        databases: DatabaseAccess,
        store: MessageStore,
        lock: WriterLock,
        catchUp: CatchUp,
        decisions: DecisionWriter,
        sorting: MessageSorting,
        countries: Countries,
        phone: AndroidPhoneFacts,
        numbers: KnownNumbers,
        phoneState: PhoneStateRepository,
        floor: Lazy<AlertFloor>,
        received: Lazy<ReceiveStore>,
        after: AfterSync,
        @ApplicationContext context: Context,
    ) = MessageWriter(
        databases = databases,
        store = store,
        access = phone,
        lock = lock,
        catchUp = catchUp,
        decisionWriter = decisions,
        sorting = sorting,
        countries = countries,
        formatter = phone,
        ownNumbers = numbers::now,
        clock = phone,
        sortedRows = after,
        codeRing = syncCodeRing(floor::get, received::get, phoneState, context.packageName),
    )

    @Provides
    @Singleton
    fun firstImport(
        store: MessageStore,
        databases: DatabaseAccess,
        writer: MessageWriter,
        phone: AndroidPhoneFacts,
    ) = FirstImport(store, databases, writer, phone)

    @Provides
    @Singleton
    fun rebuild(
        store: MessageStore,
        databases: DatabaseAccess,
        writer: MessageWriter,
    ) = Rebuild(store, databases, writer)

    @Provides
    @Singleton
    fun importController(
        @ApplicationContext context: Context,
    ): ImportController = WorkImportController(ManagedWork { WorkManager.getInstance(context) })

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What a decision changes.
    fun decisions(
        databases: DatabaseAccess,
        writer: DecisionWriter,
        catchUp: CatchUp,
        rebuild: Rebuild,
        keeper: Lazy<SnapshotKeeper>,
        app: CoroutineScope,
    ): DecisionRepository =
        StoredDecisionRepository(databases, writer, catchUp, SnapshotDecisionHook(keeper::get)) {
            app.launch { quietly(Unit) { rebuild.run() } }
        }

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What the lists read.
    fun messages(
        databases: DatabaseAccess,
        store: MessageStore,
        countries: Countries,
        phone: AndroidPhoneFacts,
        numbers: KnownNumbers,
        firstImport: FirstImport,
    ): MessageRepository =
        StoredMessageRepository(
            databases = databases,
            store = store,
            sims = phone,
            formatter = phone,
            countries = countries,
            ownNumbers = numbers::now,
            importProgress = firstImport.progress,
        )

    @Provides
    @Singleton
    fun search(
        databases: DatabaseAccess,
        store: MessageStore,
        phone: AndroidPhoneFacts,
        numbers: KnownNumbers,
    ): SearchRepository = StoredSearchRepository(databases, store, phone, numbers::now)
}
