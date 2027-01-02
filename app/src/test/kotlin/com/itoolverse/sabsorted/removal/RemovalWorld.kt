package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.backup.Locks
import com.itoolverse.sabsorted.data.derived.HitFilter
import com.itoolverse.sabsorted.data.fake.Died
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.search.IndexCleaner
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.settings.SettingsUnavailable
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.store.RemovingStore
import com.itoolverse.sabsorted.data.store.RowGuard
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.receive.ClockWatch
import com.itoolverse.sabsorted.messaging.send.Forgotten
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertTrue
import java.io.File

internal const val HOUR = 3_600_000L
internal const val DAY = 24 * HOUR

internal class MadeSettings : SettingsRepository {
    val values = MutableStateFlow(AppSettings())
    var readable = true

    override val settings: Flow<AppSettings> =
        flow {
            if (!readable) throw SettingsUnavailable()
            emit(values.value)
        }

    override suspend fun update(change: (AppSettings) -> AppSettings): Boolean {
        if (readable) values.value = change(values.value)
        return readable
    }
}

/**
 * A phone with Android's store, both databases, a clock and removal over them. Every call out of removal, and
 * every write to a database, is a point at which the process can end.
 */
internal class RemovalWorld(
    val sync: SyncWorld,
    private val folder: File,
    /** The settings removal goes by, where they are another world's. */
    private val shared: SettingsRepository? = null,
) {
    val store: FakeMessageStore get() = sync.store
    val phone get() = sync.phone
    val phoneState get() = sync.phoneState
    val settings = MadeSettings()

    var elapsed = 100 * DAY
    var boot = 1

    /** The delete the store was asked for, by ref. */
    val deleted = mutableListOf<MessageRef>()
    val alertsRemoved = mutableListOf<AlertKey>()
    var isRestoring = false

    /** Whether it cannot be told if a restore is unfinished. */
    var isRestoreUnknown = false

    /** Answers in the place of [isRestoring], where set. */
    var restoring: (suspend () -> Boolean)? = null
    var isDownloadBusy = false
    var ended = 0
    var sends: (MessageRef) -> Forgotten = { Forgotten.NONE }
    var looks = 0
    var pauses = 0
    private var isPaused = false

    /** Runs while the store's delete is asked for, before the row goes. */
    var duringDelete: suspend () -> Unit = {}

    /** Told of each message the store's delete was asked for, before the row goes. */
    var onDelete: suspend (MessageRef) -> Unit = {}

    /** Told of each message that "Delete old codes" moved to the bin, with its note as it was. */
    var onCodeBinned: suspend (MessageRef, MessageDecisionRow?) -> Unit = { _, _ -> }

    /** Runs when a backup is stopped, before the work. */
    var onPause: suspend () -> Unit = {}

    /** The records of sends that were ended. */
    val forgotten = mutableListOf<MessageRef>()

    /** Runs before each call out of removal, with its name. */
    var before: (String) -> Unit = {}

    var points = 0
        private set
    private var dieAt = Int.MAX_VALUE
    private var isCounting = false

    lateinit var removal: MessageRemoval
        private set
    lateinit var clock: ClockWatch
        private set
    val locks = Locks()

    private fun point(name: String) {
        if (!isCounting) return
        if (++points >= dieAt) throw Died()
        before(name)
    }

    private val removing =
        object : RemovingStore {
            override suspend fun guard(ref: MessageRef): RowGuard? {
                point("guard")
                return RowGuard().takeIf { phone.ready }
            }

            // As the condition of the real delete, which has its own test: the row has to hold what was read.
            override suspend fun delete(
                message: StoredMessage,
                guard: RowGuard,
            ): Boolean {
                point("delete")
                assertTrue("a delete while a backup may go on", isPaused)
                duringDelete()
                onDelete(message.ref)
                val row = now(message.ref)
                val isIt =
                    phone.ready && row != null && row.dateMs == message.dateMs &&
                        (message.ref.kind == MessageKind.MMS || row.body == message.body) &&
                        (message.ref.kind == MessageKind.MMS || row.sender == message.sender)
                if (isIt) {
                    store.remove(message.ref)
                    deleted += message.ref
                }
                point("deleted")
                return isIt
            }
        }

    init {
        open()
    }

    private suspend fun isRestoreUnfinished(): Boolean {
        check(!isRestoreUnknown)
        return restoring?.invoke() ?: isRestoring
    }

    fun open() {
        clock =
            ClockWatch(
                phoneState,
                File(folder, "noted"),
                { HighestIds(0, 0) },
                { phone.now },
                { elapsed },
                { boot },
            )
        removal =
            MessageRemoval(
                RemovalParts(
                    databases = sync.databases,
                    store = sync.store,
                    removing = removing,
                    access = phone,
                    phoneState = phoneState,
                    settings = shared ?: settings,
                    ownNumbers = { OwnNumbers() },
                    writerLock = sync.lock,
                    decisionLock = sync.decisionLock,
                    catchUp = sync.catchUp,
                    locks = locks,
                    downloads = { _, stillDue ->
                        point("download")
                        ended++
                        !isDownloadBusy && stillDue()
                    },
                    sends =
                        object : RemovalSends {
                            override suspend fun forget(
                                ref: MessageRef,
                                exactPrint: String,
                            ): Forgotten {
                                point("forget")
                                forgotten += ref
                                return sends(ref)
                            }

                            override suspend fun look() {
                                looks++
                            }
                        },
                    removeAlert = {
                        point("alert")
                        alertsRemoved += it
                    },
                    backups =
                        object : BackupPause {
                            override suspend fun <T> stopFor(work: suspend () -> T): T {
                                assertTrue(locks.removal.isLocked)
                                pauses++
                                onPause()
                                isPaused = true
                                return try {
                                    work()
                                } finally {
                                    isPaused = false
                                }
                            }
                        },
                    isRestoring = ::isRestoreUnfinished,
                    clock = clock,
                    time = PhoneTime({ phone.now }, { elapsed }, { boot }),
                    bin = { handles ->
                        point("bin")
                        val before = handles.associate { it.ref to sync.noteAt(it.ref) }
                        sync.decisions.moveOldCodesToBin(handles)
                        before.forEach { (ref, note) ->
                            if (note?.binAt == null && sync.noteAt(ref)?.binAt != null) onCodeBinned(ref, note)
                        }
                        sync.catchUp.run()
                    },
                    tidyIndex = { IndexCleaner(sync.databases).run() },
                ),
            )
        sync.driver.onStep = { _, _ -> point("database") }
        sync.store.onCall = { point(it) }
    }

    /** [MessageRemoval.atStart], and the work it launches. */
    suspend fun appStarts() = removal.atStart()

    fun restart() {
        sync.restart()
        open()
    }

    /** Time goes by as it should. */
    fun pass(ms: Long) {
        phone.now += ms
        elapsed += ms
    }

    /** Runs [work] and ends the process at the point numbered [at]. */
    suspend fun ending(
        at: Int,
        work: suspend () -> Unit,
    ) {
        points = 0
        dieAt = at
        isCounting = true
        try {
            work()
        } catch (ignored: Died) {
            // The process is gone.
        } finally {
            isCounting = false
            dieAt = Int.MAX_VALUE
        }
    }

    /** Runs [work] with [before] told of each call. */
    suspend fun watched(work: suspend () -> Unit) = ending(Int.MAX_VALUE, work)

    /** A confirmed default limit, and the time noted, as after a first start. */
    suspend fun confirmed() {
        clock.note()
        phoneState.update { it.copy(confirmedBinLimit = BinLimit.DAYS_30) }
    }

    suspend fun now(ref: MessageRef): StoredMessage? =
        (store.read(listOf(ref)) as? StoreAnswer.Rows)?.value?.firstOrNull()

    suspend fun arrive(
        id: Long,
        body: String = "Made-up line $id.",
        dateMs: Long = phone.now,
        isRead: Boolean = false,
    ): StoredMessage {
        val message = storedSms(id = id, body = body, dateMs = dateMs, isRead = isRead)
        sync.arrive(message)
        return message
    }

    suspend fun binned(vararg messages: StoredMessage) {
        sync.decisions.moveToBin(messages.map(sync::handle))
        sync.catchUp.run()
    }

    suspend fun restore(message: StoredMessage) {
        sync.decisions.takeOutOfBin(listOf(sync.handle(message)))
        sync.catchUp.run()
    }

    suspend fun delete(vararg messages: StoredMessage) = removal.deleteForever(messages.map(sync::handle))

    suspend fun bodies(): List<String> =
        listOf(MessageKind.SMS, MessageKind.MMS).flatMap { kind ->
            val stubs = (store.stubs(kind, 0, Int.MAX_VALUE) as StoreAnswer.Rows).value
            stubs.map { now(it.ref)!!.let { message -> "${message.ref.id} ${message.body}" } }
        }

    suspend fun found(words: String) =
        sync.derived
            .search()
            .hits(HitFilter(words), 10)
            .size

    suspend fun work() = sync.user.removals().unfinished()

    /** All that is kept of the messages, to compare two phones. */
    suspend fun picture(): String =
        buildString {
            appendLine(bodies())
            appendLine(sync.allNotes().map { "${it.id}:${it.providerId}:${it.binAt != null}" })
            appendLine(sync.rows().map { "${it.providerId}:${it.placement}" }.sorted())
            appendLine(work().size)
            appendLine(
                sync.user
                    .removals()
                    .all()
                    .size,
            )
        }

    suspend fun phoneStateNow() = phoneState.state.first()
}
