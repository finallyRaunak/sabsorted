package com.itoolverse.sabsorted

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.work.Configuration
import com.itoolverse.sabsorted.backup.restore.RestoreSourceProvider
import com.itoolverse.sabsorted.backup.restore.Restores
import com.itoolverse.sabsorted.backup.run.BackupRunner
import com.itoolverse.sabsorted.backup.run.BackupSource
import com.itoolverse.sabsorted.data.sync.FirstImport
import com.itoolverse.sabsorted.data.sync.ImportSource
import com.itoolverse.sabsorted.data.sync.MessageSync
import com.itoolverse.sabsorted.di.AlertSet
import com.itoolverse.sabsorted.messaging.alert.AlertActionSource
import com.itoolverse.sabsorted.messaging.alert.AlertActions
import com.itoolverse.sabsorted.messaging.alert.AlertChannels
import com.itoolverse.sabsorted.messaging.alert.OpenTarget
import com.itoolverse.sabsorted.messaging.hand.EndSource
import com.itoolverse.sabsorted.messaging.hand.ProcessEnd
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import com.itoolverse.sabsorted.messaging.mms.DownloadSource
import com.itoolverse.sabsorted.messaging.mms.Downloader
import com.itoolverse.sabsorted.messaging.mms.PictureSender
import com.itoolverse.sabsorted.messaging.receive.HeldRetries
import com.itoolverse.sabsorted.messaging.receive.HeldSource
import com.itoolverse.sabsorted.messaging.receive.SystemEvents
import com.itoolverse.sabsorted.messaging.receive.SystemSource
import com.itoolverse.sabsorted.messaging.send.Departures
import com.itoolverse.sabsorted.messaging.send.QuickReply
import com.itoolverse.sabsorted.messaging.send.QuickReplySource
import com.itoolverse.sabsorted.messaging.send.ResultRecorder
import com.itoolverse.sabsorted.messaging.send.ResultsSource
import com.itoolverse.sabsorted.messaging.send.Sender
import com.itoolverse.sabsorted.messaging.send.Sending
import com.itoolverse.sabsorted.messaging.send.SendingSource
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.removal.MessageRemoval
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import javax.inject.Inject

// The highest level Android has, so that nothing is logged.
private const val ASSERT = 7

/** Everything is [Lazy]: a process that starts for a message makes only what the message needs. */
@HiltAndroidApp
@Suppress("TooManyFunctions") // One for each part that Android starts by itself.
class SabSortedApplication :
    Application(),
    Configuration.Provider,
    EndSource,
    ImportSource,
    HeldSource,
    SystemSource,
    SendingSource,
    ResultsSource,
    DownloadSource,
    QuickReplySource,
    AlertActionSource,
    BackupSource,
    RestoreSourceProvider {
    override lateinit var processEnd: ProcessEnd
        private set

    @Inject lateinit var importer: Lazy<FirstImport>

    @Inject lateinit var keeping: Lazy<MessageSync>

    @Inject lateinit var held: Lazy<HeldRetries>

    @Inject lateinit var events: Lazy<SystemEvents>

    @Inject lateinit var sender: Lazy<Sender>

    // Not lazy: it is a number, and it is wanted on the main thread.
    @Inject lateinit var departures: Departures

    @Inject lateinit var recorder: Lazy<ResultRecorder>

    @Inject lateinit var pictureSender: Lazy<PictureSender>

    @Inject lateinit var downloader: Lazy<Downloader>

    @Inject lateinit var answers: Lazy<QuickReply>

    @Inject lateinit var alertSet: Lazy<AlertSet>

    @Inject lateinit var actions: Lazy<AlertActions>

    @Inject lateinit var backups: Lazy<BackupRunner>

    @Inject lateinit var removal: Lazy<MessageRemoval>

    @Inject lateinit var restoring: Lazy<Restores>

    @Inject lateinit var reduced: Lazy<ReducedState>

    @Inject lateinit var sorter: Lazy<MessageSorter>

    @Inject lateinit var appScope: Lazy<CoroutineScope>

    // Apart from the threads of the app's other work, and one thing at a time.
    private val aside = Executors.newSingleThreadExecutor { work -> Thread(work, "aside").apply { isDaemon = true } }

    // Before any other code of the app: from here on an error leaves a message in hand its time. The handler that
    // was there is left out on purpose: Android skips an app that crashed when it announces the message again.
    @SuppressLint("DefaultUncaughtExceptionDelegation")
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        processEnd = ProcessEnd(this)
        Thread.setDefaultUncaughtExceptionHandler(processEnd.handler())
    }

    // Nothing here is waited for: a received message may be next on this thread.
    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(ScreensWatch(::leftTheApp))
        aside { processEnd.record.prepare() }
        aside { AlertChannels(this).ensureAll() }
        aside { sorter.get().warmUp() }
        aside {
            PhoneWatch(
                screenChanged = { aside { alertSet.get().lockWatch.changed() } },
                languageChanged = { aside { AlertChannels(this).ensureAll() } },
            ).register(this)
        }
    }

    // None of these is needed for a message to be safe and alerted, so none may end the process.
    private fun aside(work: () -> Unit) = aside.execute { runCatching(work) }

    // What waits for its undo time is not sent behind the person's back.
    private fun leftTheApp() = leaveTheApp(departures, appScope.get(), sender::get, pictureSender::get)

    override suspend fun firstImport(): FirstImport = importer.get()

    override suspend fun sync(): MessageSync = keeping.get()

    override fun heldRetries(): HeldRetries = held.get()

    override fun systemEvents(): SystemEvents = events.get()

    override fun sending(): Sending = sender.get()

    override fun results(): ResultRecorder = recorder.get()

    override fun downloads(): Downloader = downloader.get()

    override fun quickReply(): QuickReply = answers.get()

    override fun alertActions(): AlertActions = actions.get()

    override fun mayDoLongWork(): Boolean = !reduced.get().isOn

    override suspend fun restores(): Restores = restoring.get()

    override fun backupRunner(): BackupRunner = backups.get()

    // Removal looks at the clock first.
    override suspend fun beforeWeeklyBackup() = removal.get().weekly()

    override fun openScreen(
        from: Context,
        target: OpenTarget,
    ) {
        // One main screen, however many alerts are tapped.
        val flags =
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        from.startActivity(Intent(from, MainActivity::class.java).addFlags(flags))
    }

    // Read when WorkManager is first used. Its own log lines would name our jobs.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(ASSERT).build()
}
