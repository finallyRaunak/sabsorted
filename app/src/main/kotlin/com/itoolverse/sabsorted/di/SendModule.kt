package com.itoolverse.sabsorted.di

import android.content.Context
import android.os.SystemClock
import androidx.work.WorkManager
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.settings.UndoTime
import com.itoolverse.sabsorted.data.store.AndroidSendStore
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.ManagedWork
import com.itoolverse.sabsorted.messaging.alert.AlertActions
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertRefresh
import com.itoolverse.sabsorted.messaging.alert.AlertStateFile
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.alert.ReadAction
import com.itoolverse.sabsorted.messaging.alert.ReplyAction
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import com.itoolverse.sabsorted.messaging.mms.PictureRows
import com.itoolverse.sabsorted.messaging.mms.SendFiles
import com.itoolverse.sabsorted.messaging.mms.filesOf
import com.itoolverse.sabsorted.messaging.send.AlertReplyNotices
import com.itoolverse.sabsorted.messaging.send.Departures
import com.itoolverse.sabsorted.messaging.send.DraftKeys
import com.itoolverse.sabsorted.messaging.send.DraftNotes
import com.itoolverse.sabsorted.messaging.send.FailedSends
import com.itoolverse.sabsorted.messaging.send.NumberDraftKeys
import com.itoolverse.sabsorted.messaging.send.OpenReplies
import com.itoolverse.sabsorted.messaging.send.QuickReply
import com.itoolverse.sabsorted.messaging.send.ReplyJournal
import com.itoolverse.sabsorted.messaging.send.ReplyNotices
import com.itoolverse.sabsorted.messaging.send.ResultBook
import com.itoolverse.sabsorted.messaging.send.ResultRecorder
import com.itoolverse.sabsorted.messaging.send.ResultWait
import com.itoolverse.sabsorted.messaging.send.SendChoices
import com.itoolverse.sabsorted.messaging.send.Sender
import com.itoolverse.sabsorted.messaging.send.SmsPort
import com.itoolverse.sabsorted.messaging.send.UndoTimer
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.util.Optional
import javax.inject.Singleton
import kotlin.random.Random

private const val SECOND_MS = 1_000L

internal val UndoTime.ms get() = seconds * SECOND_MS

/** The one lock of everything that sends or takes the result of a send. */
class SendLock {
    val mutex = Mutex()
}

/** Sending, its results and what may be answered from outside the app. One of each in the process. */
@Module
@InstallIn(SingletonComponent::class)
@Suppress("TooManyFunctions") // One for each part.
object SendModule {
    @Provides
    @Singleton
    fun sendLock() = SendLock()

    @Provides
    @Singleton
    fun departures() = Departures()

    @Provides
    @Singleton
    fun sendStore(
        @ApplicationContext context: Context,
        access: SmsAccess,
        wrapper: Optional<PartsWrapper>,
    ): SendStore = wrapper.around<SendStore>(AndroidSendStore(context, access))

    @Provides
    @Singleton
    fun failedSends(
        @ApplicationContext context: Context,
        databases: DatabaseAccess,
        alerts: MessageAlerts,
    ) = FailedSends(databases, alerts, context.filesDir, clock = System::currentTimeMillis)

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What it reads and writes.
    fun results(
        @ApplicationContext context: Context,
        databases: DatabaseAccess,
        store: SendStore,
        messages: MessageStore,
        port: SmsPort,
        lock: SendLock,
        pictures: PictureRows,
        failed: FailedSends,
    ): ResultRecorder =
        ResultBook(
            databases = databases,
            store = store,
            messages = messages,
            bootCount = port::bootCount,
            elapsedMs = port::elapsedMs,
            uptimeMs = SystemClock::uptimeMillis,
            wait = ResultWait(ManagedWork { WorkManager.getInstance(context) }),
            clock = System::currentTimeMillis,
            io = Dispatchers.IO,
            lock = lock.mutex,
            pictures = pictures,
            failures = failed,
        )

    @Provides
    @Singleton
    fun draftNotes(
        @ApplicationContext context: Context,
    ) = DraftNotes(context.filesDir)

    /** The key a message of the chat gets when it is stored: the country of each SIM is found the same way. */
    @Provides
    @Singleton
    fun draftKeys(
        formatter: NumberFormatter,
        port: SmsPort,
        countries: Countries,
        numbers: KnownNumbers,
    ): DraftKeys =
        NumberDraftKeys(
            formatter = formatter,
            simCountries = {
                port
                    .sims()
                    .orEmpty()
                    .mapNotNull { sim -> countries.ofSim(sim.subId)?.let { sim.subId to it } }
                    .toMap()
            },
            ownNumbers = numbers::now,
        )

    /** A send that waits for undo is lost to the timer when the process ends, and is then a draft again. */
    @Provides
    fun undoTimer(app: CoroutineScope) =
        UndoTimer { delayMs, work ->
            app.launch {
                delay(delayMs)
                work()
            }
        }

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What it reads and writes.
    fun sender(
        databases: DatabaseAccess,
        store: SendStore,
        messages: MessageStore,
        port: SmsPort,
        access: SmsAccess,
        results: ResultRecorder,
        settings: SettingsRepository,
        timer: UndoTimer,
        notes: DraftNotes,
        keys: DraftKeys,
        lock: SendLock,
        departures: Departures,
        numbers: KnownNumbers,
        files: SendFiles,
    ) = Sender(
        databases = databases,
        store = store,
        messages = messages,
        port = port,
        access = access,
        results = results,
        choices = { settings.settings.first().let { SendChoices(it.undoTime.ms, it.deliveryReports, it.newChatSim) } },
        timer = timer,
        clock = System::currentTimeMillis,
        io = Dispatchers.IO,
        notes = notes,
        draftKeys = keys,
        lock = lock.mutex,
        departures = departures,
        ownNumbers = numbers::now,
        deleteFiles = { send -> filesOf(send).forEach { files.delete(it) } },
    )

    /** Shared by the answer from the call screen and the one typed into an alert, as both write one file. */
    @Provides
    @Singleton
    fun replyJournal(
        @ApplicationContext context: Context,
        notes: DraftNotes,
    ) = ReplyJournal(context.filesDir, notes, clock = System::currentTimeMillis)

    @Provides
    fun replyNotices(
        alerts: MessageAlerts,
        failed: FailedSends,
    ): ReplyNotices =
        AlertReplyNotices(
            failed = failed,
            lost = { chatKey ->
                alerts.problem(AlertKey.Problem(ProblemKind.REPLY_LOST, Random.nextLong(1, Long.MAX_VALUE)), chatKey)
            },
        )

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What an answer asks for.
    fun quickReply(
        sender: Sender,
        port: SmsPort,
        keys: DraftKeys,
        journal: ReplyJournal,
        notices: ReplyNotices,
        reduced: ReducedState,
    ) = QuickReply(sender.replies, port::sims, keys, journal, notices, isReduced = { reduced.isOn })

    @Provides
    @Singleton
    fun readAction(
        messages: MessageStore,
        access: SmsAccess,
    ) = ReadAction(messages, access)

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What an answer asks for.
    fun replyAction(
        @ApplicationContext context: Context,
        sender: Sender,
        messages: MessageStore,
        port: SmsPort,
        keys: DraftKeys,
        journal: ReplyJournal,
        notices: ReplyNotices,
        read: ReadAction,
        alerts: AlertSet,
        state: AlertStateFile,
        reduced: ReducedState,
    ) = ReplyAction(
        replies = sender.replies,
        messages = messages,
        sims = port::sims,
        simFor = sender::simFor,
        keys = keys,
        taken = journal,
        open = OpenReplies(context.filesDir, clock = System::currentTimeMillis),
        keepDraft = sender.drafts::appendFromOutside,
        isHandedIn = sender.drafts::hasTaken,
        notices = notices,
        read = read,
        settling = alerts.settling,
        refresh = AlertRefresh(context)::again,
        privacy = { state.read()?.privacy },
        isReduced = { reduced.isOn },
    )

    @Provides
    @Singleton
    fun alertActions(
        alerts: AlertSet,
        read: ReadAction,
        reply: ReplyAction,
    ) = AlertActions(alerts.settling, alerts.copy::button, read, reply::reply)
}
