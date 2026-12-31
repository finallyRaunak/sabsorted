package com.itoolverse.sabsorted.di

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.repository.ImportController
import com.itoolverse.sabsorted.data.repository.ImportProgress
import com.itoolverse.sabsorted.data.search.IndexCleaner
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.sync.Arrivals
import com.itoolverse.sabsorted.data.sync.ContactChanges
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.DataStartup
import com.itoolverse.sabsorted.data.sync.FirstImport
import com.itoolverse.sabsorted.data.sync.KeepingUp
import com.itoolverse.sabsorted.data.sync.LightPass
import com.itoolverse.sabsorted.data.sync.MessageSync
import com.itoolverse.sabsorted.data.sync.MessageWriter
import com.itoolverse.sabsorted.data.sync.OwnNumberChange
import com.itoolverse.sabsorted.data.sync.Rebuild
import com.itoolverse.sabsorted.messaging.alert.SnapshotRefresh
import com.itoolverse.sabsorted.messaging.receive.MessagingStart
import com.itoolverse.sabsorted.messaging.receive.StartReason
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import javax.inject.Singleton

/** What keeps the data in step with Android's store, the contacts and the SIMs. One of each in the process. */
@Module
@InstallIn(SingletonComponent::class)
object SyncModule {
    @Provides
    @Singleton
    fun contacts(
        databases: DatabaseAccess,
        lock: WriterLock,
        phone: AndroidPhoneFacts,
        numbers: KnownNumbers,
    ) = ContactChanges(phone, databases, lock, phone, numbers::now)

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What it reads and writes.
    fun arrivals(
        store: MessageStore,
        writer: MessageWriter,
        databases: DatabaseAccess,
        lock: WriterLock,
        contacts: ContactChanges,
        phone: AndroidPhoneFacts,
    ) = Arrivals(store, writer, databases, lock, contacts, phone)

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What the pass needs.
    fun pass(
        store: MessageStore,
        databases: DatabaseAccess,
        writer: MessageWriter,
        arrivals: Arrivals,
        lock: WriterLock,
        catchUp: CatchUp,
        phone: AndroidPhoneFacts,
        numbers: KnownNumbers,
    ) = LightPass(store, databases, writer, arrivals, lock, catchUp, phone, numbers::now, phone)

    @Provides
    @Singleton
    fun sync(
        pass: LightPass,
        contacts: ContactChanges,
        arrivals: Arrivals,
        store: MessageStore,
        rebuild: Rebuild,
    ) = MessageSync(pass, contacts, arrivals, store, rebuild)

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What it reads and writes.
    fun ownNumbers(
        phone: AndroidPhoneFacts,
        phoneState: PhoneStateRepository,
        store: MessageStore,
        databases: DatabaseAccess,
        lock: WriterLock,
        countries: Countries,
        refresh: SnapshotRefresh,
    ) = OwnNumberChange(
        source = phone::ownNumbers,
        settings = phoneState,
        store = store,
        databases = databases,
        lock = lock,
        countries = countries,
        formatter = phone,
        onRenamed = refresh,
    )

    @Provides
    @Singleton
    @Suppress("LongParameterList") // One for each step.
    fun startup(
        databases: DatabaseAccess,
        phone: AndroidPhoneFacts,
        lock: WriterLock,
        ownNumbers: OwnNumberChange,
        catchUp: CatchUp,
        sync: MessageSync,
        contacts: ContactChanges,
        imports: ImportController,
        rebuild: Rebuild,
        cleaner: IndexCleaner,
    ) = DataStartup(
        databases = databases,
        access = phone,
        lock = lock,
        ownNumbers = ownNumbers,
        catchUp = catchUp,
        sync = sync,
        contacts = contacts,
        imports = imports,
        rebuild = rebuild,
        cleaner = cleaner,
    )

    @Provides
    @Singleton
    fun indexCleaner(databases: DatabaseAccess) = IndexCleaner(databases)

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What it calls and watches.
    fun keepingUp(
        app: CoroutineScope,
        start: MessagingStart,
        sync: MessageSync,
        store: MessageStore,
        cleaner: IndexCleaner,
        lock: WriterLock,
        firstImport: FirstImport,
    ) = KeepingUp(
        app = app,
        opened = { start.run(StartReason.APP_OPENED) },
        changed = {
            sync.onStoreChanged()
            lock.withLock { cleaner.run() }
        },
        changes = store::changes,
        lost = firstImport.progress.filter { it == ImportProgress.NotStarted }.map { },
    )
}
