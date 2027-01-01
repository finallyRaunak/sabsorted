package com.itoolverse.sabsorted.di

import android.content.Context
import android.os.SystemClock
import com.itoolverse.sabsorted.backup.Locks
import com.itoolverse.sabsorted.backup.run.BackupRunner
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.DecisionLock
import com.itoolverse.sabsorted.data.decisions.DecisionWriter
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.search.IndexCleaner
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.AndroidRemovingStore
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.RemovingStore
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.hand.ProcessEnd
import com.itoolverse.sabsorted.messaging.mms.Downloader
import com.itoolverse.sabsorted.messaging.receive.ClockWatch
import com.itoolverse.sabsorted.messaging.send.FailedSends
import com.itoolverse.sabsorted.messaging.send.Forgotten
import com.itoolverse.sabsorted.messaging.send.Sender
import com.itoolverse.sabsorted.removal.BackupPause
import com.itoolverse.sabsorted.removal.DownloadEnder
import com.itoolverse.sabsorted.removal.MessageRemoval
import com.itoolverse.sabsorted.removal.PhoneTime
import com.itoolverse.sabsorted.removal.Removal
import com.itoolverse.sabsorted.removal.RemovalParts
import com.itoolverse.sabsorted.removal.RemovalSends
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import java.util.Optional
import javax.inject.Singleton

private class SendsOf(
    private val sender: Lazy<Sender>,
    private val failed: Lazy<FailedSends>,
) : RemovalSends {
    override suspend fun forget(
        ref: MessageRef,
        exactPrint: String,
    ): Forgotten = sender.get().forget(ref, exactPrint)

    override suspend fun look() = failed.get().look()
}

private class PauseOf(
    private val runner: Lazy<BackupRunner>,
) : BackupPause {
    override suspend fun <T> stopFor(work: suspend () -> T): T = runner.get().stopFor(work)
}

/** Removing messages for good. One in the process, as it holds the removal lock for its runs. */
@Module
@InstallIn(SingletonComponent::class)
object RemovalModule {
    @Provides
    @Singleton
    fun removingStore(
        @ApplicationContext context: Context,
        phone: AndroidPhoneFacts,
        wrapper: Optional<PartsWrapper>,
    ): RemovingStore = wrapper.around<RemovingStore>(AndroidRemovingStore(context, phone))

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What removal reads, writes and asks.
    fun messageRemoval(
        databases: DatabaseAccess,
        store: MessageStore,
        removing: RemovingStore,
        phone: AndroidPhoneFacts,
        phoneState: PhoneStateRepository,
        settings: SettingsRepository,
        numbers: KnownNumbers,
        writerLock: WriterLock,
        decisionLock: DecisionLock,
        decisions: DecisionWriter,
        catchUp: CatchUp,
        locks: Locks,
        downloader: Lazy<Downloader>,
        sender: Lazy<Sender>,
        failed: Lazy<FailedSends>,
        alerts: Lazy<MessageAlerts>,
        runner: Lazy<BackupRunner>,
        clock: ClockWatch,
        end: ProcessEnd,
        cleaner: IndexCleaner,
        app: CoroutineScope,
    ) = MessageRemoval(
        RemovalParts(
            databases = databases,
            store = store,
            removing = removing,
            access = phone,
            phoneState = phoneState,
            settings = settings,
            ownNumbers = numbers::now,
            writerLock = writerLock,
            decisionLock = decisionLock,
            catchUp = catchUp,
            locks = locks,
            downloads = DownloadEnder { message, stillDue -> downloader.get().end(message, stillDue) },
            sends = SendsOf(sender, failed),
            removeAlert = { alerts.get().remove(it) },
            backups = PauseOf(runner),
            isRestoring = { databases.requireUser { it.backups().unfinishedRestores() }.isNotEmpty() },
            clock = clock,
            time = PhoneTime(System::currentTimeMillis, SystemClock::elapsedRealtime, end::bootCount),
            // Not through the repository: that is the person's own act, and can be undone.
            bin = {
                decisions.moveOldCodesToBin(it)
                catchUp.run()
            },
            tidyIndex = { writerLock.withLock { cleaner.run() } },
            scope = app,
        ),
    )

    @Provides
    fun removal(removal: MessageRemoval): Removal = removal
}
