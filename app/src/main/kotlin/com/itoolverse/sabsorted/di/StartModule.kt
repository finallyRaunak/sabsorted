package com.itoolverse.sabsorted.di

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import androidx.work.WorkManager
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.SettingsStore
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.DataStartup
import com.itoolverse.sabsorted.data.sync.ManagedWork
import com.itoolverse.sabsorted.data.sync.MessageSync
import com.itoolverse.sabsorted.messaging.alert.AlertStateFile
import com.itoolverse.sabsorted.messaging.alert.AndroidSimCountries
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.ReplyAction
import com.itoolverse.sabsorted.messaging.alert.SnapshotKeeper
import com.itoolverse.sabsorted.messaging.hand.InHand
import com.itoolverse.sabsorted.messaging.hand.ProcessEnd
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import com.itoolverse.sabsorted.messaging.mms.Notices
import com.itoolverse.sabsorted.messaging.mms.Pictures
import com.itoolverse.sabsorted.messaging.receive.AfterReceive
import com.itoolverse.sabsorted.messaging.receive.AfterSync
import com.itoolverse.sabsorted.messaging.receive.AlertFloor
import com.itoolverse.sabsorted.messaging.receive.AlertMemory
import com.itoolverse.sabsorted.messaging.receive.AlertUpdates
import com.itoolverse.sabsorted.messaging.receive.AndroidPduReader
import com.itoolverse.sabsorted.messaging.receive.AppStartWork
import com.itoolverse.sabsorted.messaging.receive.CheckedPhone
import com.itoolverse.sabsorted.messaging.receive.ClockWatch
import com.itoolverse.sabsorted.messaging.receive.CreatorCheck
import com.itoolverse.sabsorted.messaging.receive.DerivedCodeRows
import com.itoolverse.sabsorted.messaging.receive.DerivedMarks
import com.itoolverse.sabsorted.messaging.receive.FloorKeeper
import com.itoolverse.sabsorted.messaging.receive.FollowReceive
import com.itoolverse.sabsorted.messaging.receive.HeldRetries
import com.itoolverse.sabsorted.messaging.receive.HoldRetry
import com.itoolverse.sabsorted.messaging.receive.LateCodes
import com.itoolverse.sabsorted.messaging.receive.MessagingStart
import com.itoolverse.sabsorted.messaging.receive.MissedAlerts
import com.itoolverse.sabsorted.messaging.receive.ReceiveParts
import com.itoolverse.sabsorted.messaging.receive.Receiver
import com.itoolverse.sabsorted.messaging.receive.ReserveFile
import com.itoolverse.sabsorted.messaging.receive.StartCalls
import com.itoolverse.sabsorted.messaging.receive.StartStepName
import com.itoolverse.sabsorted.messaging.receive.StorageWatch
import com.itoolverse.sabsorted.messaging.receive.SystemEvents
import com.itoolverse.sabsorted.messaging.receive.readOrNone
import com.itoolverse.sabsorted.messaging.send.Sender
import com.itoolverse.sabsorted.messaging.send.Sending
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import java.io.File
import javax.inject.Singleton

/** One check for alerts still owed at a time, of whichever kind. */
class AlertCheckLock {
    val mutex = Mutex()
}

/** At a start the sends are settled first; only then is it known which typed answers did not go. */
private class RecoveredSending(
    private val sender: Sender,
    private val replies: suspend () -> Unit,
) : Sending by sender {
    override suspend fun recover() {
        try {
            sender.recover()
        } finally {
            replies()
        }
    }
}

/** What a start of the process, an opening of the app and the time after a received message set going. */
@Module
@InstallIn(SingletonComponent::class)
@Suppress("TooManyFunctions") // One for each part.
object StartModule {
    @Provides
    fun receiveParts(
        @ApplicationContext context: Context,
    ): ReceiveParts = EntryPointAccessors.fromApplication(context, AppReceiveEntryPoint::class.java)

    @Provides
    @Singleton
    fun checkLock() = AlertCheckLock()

    @Provides
    @Singleton
    fun checkedPhone(
        @ApplicationContext context: Context,
        access: SmsAccess,
        state: PhoneStateRepository,
        end: ProcessEnd,
    ) = CheckedPhone(
        access = access,
        state = state,
        ownPackage = context.packageName,
        elapsed = SystemClock::elapsedRealtime,
        bootCount = end::bootCount,
    )

    @Provides
    @Singleton
    fun notices(
        pictures: PictureStore,
        parts: ReceiveParts,
    ) = Notices({ pictures }, parts::heldFiles)

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What it tries again with.
    fun heldRetries(
        @ApplicationContext context: Context,
        parts: ReceiveParts,
        inHand: InHand,
        notices: Notices,
        end: ProcessEnd,
        access: SmsAccess,
        after: Lazy<AfterReceive>,
    ): HeldRetries {
        val retry =
            HoldRetry(
                parts = parts,
                receiver = Receiver(parts, AndroidPduReader, after::get, SystemClock::elapsedRealtime),
                inHand = inHand,
                notices = { notices },
                reader = AndroidPduReader,
                appVersion = end.appVersion,
                access = access,
            )
        return HeldRetries(retry::waitingSince, ManagedWork { WorkManager.getInstance(context) })
    }

    @Provides
    @Singleton
    fun derivedMarks(
        databases: DatabaseAccess,
        reduced: ReducedState,
    ) = DerivedMarks(databases, { reduced.isOn })

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What the check reads.
    fun missedAlerts(
        parts: ReceiveParts,
        inHand: InHand,
        phone: CheckedPhone,
        notices: Notices,
        marks: DerivedMarks,
        lock: AlertCheckLock,
        messages: MessageStore,
        numbers: KnownNumbers,
    ) = MissedAlerts(
        parts,
        inHand,
        phone,
        { notices },
        marks::of,
        lock.mutex,
        read = messages::readOrNone,
        ownNumbers = numbers::now,
    )

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What the check reads.
    fun lateCodes(
        parts: ReceiveParts,
        inHand: InHand,
        phone: CheckedPhone,
        databases: DatabaseAccess,
        messages: MessageStore,
        memory: AlertMemory,
        lock: AlertCheckLock,
        after: Lazy<AfterSync>,
        numbers: KnownNumbers,
    ) = LateCodes(
        parts = parts,
        inHand = inHand,
        phone = phone,
        rows = DerivedCodeRows(databases),
        read = messages::readOrNone,
        alerted = memory,
        turn = lock.mutex,
        // As after a rebuild: only the codes are looked at once more.
        again = { after.get().sorted(it, true) },
        ownNumbers = numbers::now,
    )

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What the check reads.
    fun alertUpdates(
        parts: ReceiveParts,
        inHand: InHand,
        phone: CheckedPhone,
        marks: DerivedMarks,
        messages: MessageStore,
        after: Lazy<AfterSync>,
        numbers: KnownNumbers,
    ) = AlertUpdates(
        parts,
        inHand,
        phone,
        marks::of,
        messages::readOrNone,
        { after.get().sorted(it, false) },
        ownNumbers = numbers::now,
    )

    @Provides
    @Singleton
    fun afterSync(
        app: CoroutineScope,
        codes: Lazy<LateCodes>,
        updates: Lazy<AlertUpdates>,
    ) = AfterSync(app, Dispatchers.IO, codes::get, updates::get)

    @Provides
    @Singleton
    fun clockWatch(
        @ApplicationContext context: Context,
        state: PhoneStateRepository,
        messages: MessageStore,
        end: ProcessEnd,
    ) = ClockWatch(
        phoneState = state,
        noted = File(context.noBackupFilesDir, "noted"),
        highestIds = { (messages.highestIds() as? StoreAnswer.Rows)?.value },
        elapsed = SystemClock::elapsedRealtime,
        bootCount = end::bootCount,
    )

    @Provides
    @Singleton
    fun floorKeeper(
        @ApplicationContext context: Context,
        floor: AlertFloor,
        store: ReceiveStore,
        state: PhoneStateRepository,
        access: SmsAccess,
    ) = FloorKeeper({ floor }, { store }, state, access, context.packageName)

    // What may be cleared for a file of ours is not free for Android's own store of messages.
    @SuppressLint("UsableSpace")
    @Provides
    @Singleton
    fun storageWatch(
        @ApplicationContext context: Context,
        alerts: Lazy<MessageAlerts>,
        access: SmsAccess,
    ) = StorageWatch(
        freeBytes = { context.filesDir.usableSpace },
        warned = File(context.noBackupFilesDir, "warned"),
        alerts = alerts::get,
        access = access,
    )

    @Provides
    @Singleton
    @Suppress("LongParameterList") // What it reads and writes.
    fun snapshotKeeper(
        @ApplicationContext context: Context,
        file: AlertStateFile,
        databases: DatabaseAccess,
        settings: SettingsStore,
        state: PhoneStateRepository,
        app: CoroutineScope,
    ) = SnapshotKeeper(file, databases, settings, state, app, sims = AndroidSimCountries(context))

    @Provides
    @Singleton
    @Suppress("LongParameterList") // One for each step.
    fun startWork(
        held: Lazy<HeldRetries>,
        reserve: ReserveFile,
        access: SmsAccess,
        data: Lazy<DataStartup>,
        keeper: Lazy<SnapshotKeeper>,
        clock: Lazy<ClockWatch>,
        floor: Lazy<FloorKeeper>,
        missed: Lazy<MissedAlerts>,
        sender: Lazy<Sender>,
        reply: Lazy<ReplyAction>,
        pictures: Lazy<Pictures>,
        codes: Lazy<LateCodes>,
        storage: Lazy<StorageWatch>,
        long: Lazy<LongWork>,
    ) = AppStartWork(
        calls =
            StartCalls(
                heldRetries = { held.get().now() },
                // Without the role nothing is received, so no space is taken for it.
                reserve = { if (access.isReady()) reserve.prepare() },
                data = { data.get().run() },
                snapshot = { keeper.get().refresh() },
                appOpened = {
                    data.get().run()
                    // A SIM may have been put in since the process began.
                    keeper.get().refresh()
                    long.get().begin(StartStepName.REMOVALS)
                },
                longWork = { long.get().begin(it) },
            ),
        clock = clock::get,
        floor = floor::get,
        missed = missed::get,
        sending = { RecoveredSending(sender.get()) { reply.get().recover() } },
        pictures = pictures::get,
        afterSorting = codes::get,
        storage = storage::get,
    )

    @Provides
    @Singleton
    fun messagingStart(
        reduced: ReducedState,
        sync: Lazy<MessageSync>,
        pictures: Lazy<Pictures>,
        work: AppStartWork,
        app: CoroutineScope,
    ) = MessagingStart(
        reduced = reduced,
        sort = { sync.get().onMessageStored(it) },
        fetch = { pictures.get().fetch(it, byPerson = false) },
        isMissedWhole = { work.isMissedWhole },
        scope = app,
        work = work::run,
    )

    @Provides
    @Singleton
    fun afterReceive(
        @ApplicationContext context: Context,
        store: ReceiveStore,
        state: PhoneStateRepository,
        app: CoroutineScope,
        start: Lazy<MessagingStart>,
    ): AfterReceive =
        FollowReceive(app, Dispatchers.IO, CreatorCheck({ store }, state, context.packageName), start::get)

    @Provides
    @Singleton
    fun systemEvents(
        start: Lazy<MessagingStart>,
        state: PhoneStateRepository,
        alerts: Lazy<MessageAlerts>,
    ) = SystemEvents(start::get, state, alerts::get)
}
