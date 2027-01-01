// One process of the app: its parts joined as StartModule and the application join them.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.leaveTheApp
import com.itoolverse.sabsorted.messaging.alert.SnapshotKeeper
import com.itoolverse.sabsorted.messaging.mms.Notices
import com.itoolverse.sabsorted.messaging.receive.AfterReceive
import com.itoolverse.sabsorted.messaging.receive.AfterSync
import com.itoolverse.sabsorted.messaging.receive.AlertUpdates
import com.itoolverse.sabsorted.messaging.receive.AppStartWork
import com.itoolverse.sabsorted.messaging.receive.ArrivalClock
import com.itoolverse.sabsorted.messaging.receive.CheckedPhone
import com.itoolverse.sabsorted.messaging.receive.ClockWatch
import com.itoolverse.sabsorted.messaging.receive.CreatorCheck
import com.itoolverse.sabsorted.messaging.receive.Deliveries
import com.itoolverse.sabsorted.messaging.receive.DerivedCodeRows
import com.itoolverse.sabsorted.messaging.receive.DerivedMarks
import com.itoolverse.sabsorted.messaging.receive.FloorKeeper
import com.itoolverse.sabsorted.messaging.receive.FollowReceive
import com.itoolverse.sabsorted.messaging.receive.HeldRetries
import com.itoolverse.sabsorted.messaging.receive.HoldMemory
import com.itoolverse.sabsorted.messaging.receive.HoldRetry
import com.itoolverse.sabsorted.messaging.receive.LateCodes
import com.itoolverse.sabsorted.messaging.receive.MessagingStart
import com.itoolverse.sabsorted.messaging.receive.MissedAlerts
import com.itoolverse.sabsorted.messaging.receive.ReceiveMemory
import com.itoolverse.sabsorted.messaging.receive.Receiver
import com.itoolverse.sabsorted.messaging.receive.StartCalls
import com.itoolverse.sabsorted.messaging.receive.StartStepName
import com.itoolverse.sabsorted.messaging.receive.StorageWatch
import com.itoolverse.sabsorted.messaging.receive.SystemEvents
import com.itoolverse.sabsorted.messaging.receive.readOrNone
import com.itoolverse.sabsorted.messaging.send.Killed
import com.itoolverse.sabsorted.messaging.send.Sending
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import java.io.File
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

internal class Process(
    private val phone: Phone,
) : AutoCloseable {
    private val scheduler = TestCoroutineScheduler()

    private val app =
        CoroutineScope(
            SupervisorJob() + StandardTestDispatcher(scheduler) +
                CoroutineExceptionHandler { _, thrown -> if (thrown !is Killed) phone.errors += thrown },
        )

    val databases = GatedDatabases(phone)
    private val store = StoreMessages(phone)
    val receive: ReceiveSide =
        ReceiveSide(phone) { key -> app.launch { runCatching { codeRows.setAlerted(key.ref, key.arrivedMs) } } }
    private val codeRows = DerivedCodeRows(databases)
    private val keeper: SnapshotKeeper by lazy {
        SnapshotKeeper(
            receive.state,
            databases,
            phone.settings,
            phone.phoneState,
            app,
            io = Dispatchers.Unconfined,
            sims = { mapOf(1 to "in", 2 to "in") },
        )
    }
    private val checkLock = Mutex()
    private val alertMemory = receive.memory
    private val holdMemory = HoldMemory()
    private val checked =
        CheckedPhone(phone.access, phone.phoneState, PACKAGE, { phone.now }, phone.clock::now, { phone.boot })
    private val marks =
        DerivedMarks(
            databases,
            { receive.reduced.isOn },
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
    private val notices = Notices({ receive.pictures }, receive::heldFiles)

    private val afterSync: AfterSync = AfterSync(app, Dispatchers.Unconfined, { lateCodes }, { updates })
    val data: DataParts =
        DataParts(phone, databases, store, app, { keeper }, { receive.floor }, { receive.store }, afterSync)
    private val lateCodes: LateCodes by lazy {
        LateCodes(
            parts = receive,
            inHand = receive.inHand,
            phone = checked,
            rows = codeRows,
            read = data.store::readOrNone,
            alerted = alertMemory,
            holdMemory = holdMemory,
            turn = checkLock,
            unsavedWaitMs = 0,
            again = { afterSync.sorted(it, true) },
        )
    }
    private val updates: AlertUpdates by lazy {
        AlertUpdates(
            receive,
            receive.inHand,
            checked,
            marks::of,
            data.store::readOrNone,
            { afterSync.sorted(it, false) },
            unsavedWaitMs = 0,
        )
    }
    val send = SendSide(phone, data, receive, app)

    private val memory = ReceiveMemory(ArrivalClock { phone.now }, Deliveries())
    private val after: AfterReceive by lazy {
        FollowReceive(app, Dispatchers.Unconfined, CreatorCheck({ receive.store }, phone.phoneState, PACKAGE)) {
            start
        }
    }
    val receiver = Receiver(receive, READER, { after }, phone.clock::now, memory)
    private val retry =
        HoldRetry(
            parts = receive,
            receiver = receiver,
            inHand = receive.inHand,
            notices = { notices },
            reader = READER,
            appVersion = 7,
            access = phone.access,
            memory = holdMemory,
        )
    val heldRetries = HeldRetries(retry::waitingSince, phone.work) { phone.now }
    val receiveNotices = notices

    private val missed =
        MissedAlerts(
            receive,
            receive.inHand,
            checked,
            { notices },
            marks::of,
            checkLock,
            memory = holdMemory,
            unsavedWaitMs = 0,
        )
    private val clockWatch =
        ClockWatch(
            phoneState = phone.phoneState,
            files = phone.files,
            noted = File(phone.folder, "noted"),
            highestIds = { (data.store.highestIds() as? StoreAnswer.Rows)?.value },
            clock = { phone.now },
            elapsed = phone.clock::now,
            bootCount = { phone.boot },
        )
    private val floorKeeper =
        FloorKeeper({ receive.floor }, { receive.store }, phone.phoneState, phone.access, PACKAGE) { phone.now }
    private val storage =
        StorageWatch(
            freeBytes = { Long.MAX_VALUE },
            warned = File(phone.folder, "warned"),
            alerts = { receive.alerts },
            access = phone.access,
        )

    private val sending =
        object : Sending by send.sender {
            override suspend fun recover() {
                try {
                    send.sender.recover()
                } finally {
                    send.replyAction.recover()
                }
            }
        }
    private val work =
        AppStartWork(
            calls =
                StartCalls(
                    heldRetries = { heldRetries.now() },
                    reserve = { if (phone.access.isReady()) receive.reserve.prepare() },
                    data = { data.startup.run() },
                    snapshot = { keeper.refresh() },
                    appOpened = {
                        data.startup.run()
                        keeper.refresh()
                        long?.longWork?.begin(StartStepName.REMOVALS)
                    },
                    longWork = { long?.longWork?.begin(it) },
                ),
            clock = { clockWatch },
            floor = { floorKeeper },
            missed = { missed },
            sending = { sending },
            pictures = { send.pictures },
            afterSorting = { lateCodes },
            storage = { storage },
        )
    val start: MessagingStart =
        MessagingStart(
            reduced = receive.reduced,
            sort = { data.sync.onMessageStored(it) },
            fetch = { send.pictures.fetch(it, byPerson = false) },
            isMissedWhole = { work.isMissedWhole },
            scope = app,
            work = work::run,
        )
    val events = SystemEvents({ start }, phone.phoneState) { receive.alerts }

    val long: LongSide? =
        phone.long?.let {
            LongSide(
                phone,
                it,
                data,
                receive,
                send,
                clockWatch,
                app,
                StandardTestDispatcher(scheduler),
                keeper = { keeper.refresh() },
            )
        }

    private var imported = 0

    /** Work on the application's scope, as a receiver or a screen starts it. */
    fun launch(work: suspend Process.() -> Unit) {
        app.launch { work() }
    }

    /** [work] up to its first wait, here and now: a broadcast that arrives in the middle of other work. */
    fun launchNow(work: suspend Process.() -> Unit) {
        app.launch(start = CoroutineStart.UNDISPATCHED) { work() }
    }

    /** What a screen's lifecycle queues: not run until let go, as the main thread may be slow to reach it. */
    private val screens = Held(app.coroutineContext[ContinuationInterceptor] as CoroutineDispatcher)

    /** The app goes off screen, as SabSortedApplication does it; the cleanup waits for [letCleanUp]. */
    fun leave() {
        screens.isHeld = true
        leaveTheApp(send.sender.departures, CoroutineScope(app.coroutineContext + screens), { send.sender }) {
            send.pictureSender
        }
    }

    fun letCleanUp() = screens.letGo()

    /** Runs all that can run now. */
    fun pump() {
        scheduler.runCurrent()
        if (data.imports.starts > imported) {
            imported = data.imports.starts
            launch { data.firstImport.run() }
            scheduler.runCurrent()
        }
    }

    fun passes(ms: Long) {
        scheduler.advanceTimeBy(ms)
        pump()
    }

    override fun close() = databases.close()
}

/** Keeps what it is given while [isHeld]. */
internal class Held(
    private val real: CoroutineDispatcher,
) : CoroutineDispatcher() {
    var isHeld = false
    private val queued = mutableListOf<Pair<CoroutineContext, Runnable>>()

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        if (isHeld) queued += context to block else real.dispatch(context, block)
    }

    fun letGo() {
        isHeld = false
        queued.toList().also { queued.clear() }.forEach { (context, block) -> real.dispatch(context, block) }
    }
}
