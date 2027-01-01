package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.db.GuardedDriver
import com.itoolverse.sabsorted.data.db.openUser
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.fake.CrashingDriver
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.Notice
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.DownloadRow
import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.SeenMarks
import com.itoolverse.sabsorted.messaging.fake.FakeAlertStateFile
import com.itoolverse.sabsorted.messaging.fake.FakeFetchedTables
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeMmsPort
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveStore
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveTables
import com.itoolverse.sabsorted.messaging.fake.MadePhone
import com.itoolverse.sabsorted.messaging.fake.MmsCall
import com.itoolverse.sabsorted.messaging.fake.TablesMessageStore
import com.itoolverse.sabsorted.messaging.fake.fakeFetchedStore
import com.itoolverse.sabsorted.messaging.fake.fakePictureStore
import com.itoolverse.sabsorted.messaging.receive.AlertFloor
import com.itoolverse.sabsorted.messaging.receive.AlertMemory
import com.itoolverse.sabsorted.messaging.receive.BoundedCheck
import com.itoolverse.sabsorted.messaging.receive.HeldFiles
import com.itoolverse.sabsorted.messaging.receive.ReceiveParts
import com.itoolverse.sabsorted.messaging.receive.RecordedAlerts
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.rules.TemporaryFolder
import java.io.Closeable

internal const val START_MS = 1_800_000_000_000L
internal const val MINUTE = 60_000L
internal const val PLACE = "http://mmsc.invalid/1"

/** One phone: user.db, Android's store and MMS service, the alerts, and the process that fetches. */
internal class DownloadWorld(
    /** What the downloader is given for its files, in place of the real ones over this folder. */
    inner: (MmsFiles, java.io.File) -> MmsFiles = { real, _ -> real },
) : Closeable {
    private val folder = TemporaryFolder().apply { create() }
    private val disk = MemoryDisk()
    val driver = CrashingDriver(GuardedDriver(disk))
    val android = FakeReceiveTables()
    val phone = MadePhone()
    val tables = FakeFetchedTables(android)
    val pictures = fakePictureStore(android, phone)
    val messages = TablesMessageStore(android, tables, phone)
    private val mmsFolder = folder.newFolder("mms")
    val files: MmsFiles = inner(FolderMmsFiles(mmsFolder), mmsFolder)
    val port = FakeMmsPort()
    val state = FakeAlertStateFile(AlertState())
    val work = NotedWork()
    var now = START_MS
    var choices: DownloadChoices? = DownloadChoices(isAutomatic = true, isAllowedRoaming = false)
    var deleting = emptySet<Long>()

    /** The lock that a placing of every row holds for long. */
    val writerLock = WriterLock()

    /** This phone's numbers, as far as they are known. */
    var own = OwnNumbers()

    /** Files whose name starts with this cannot be written; no name starts with a space. */
    var refusedFiles = " "

    /** What goes on beside the process at any of its places. */
    var meanwhile: () -> Unit = {}
    val stored = mutableListOf<MessageRef>()

    /** Counts the places where the process can end; it ends at [dieAt]. */
    var points = 0
        private set
    var dieAt = Int.MAX_VALUE

    /** Where user.db and the fetched files are. */
    val userFolder get() = folder.root

    val alerts =
        FakeMessageAlerts(
            object : SeenMarks {
                override fun set(
                    key: AlertKey,
                    seen: Boolean,
                ) = key is AlertKey.Row && pictures.setSeen(key.ref, key.arrivedMs, seen)

                override fun isSeen(key: AlertKey): Boolean? = error("not asked")
            },
        )

    /** What this process has heard its alerts do. */
    private var memory = AlertMemory()

    private val opened = mutableListOf<UserDatabase>()
    private var database: UserDatabase = open()
    private val databases =
        object : OpenDatabases({ database }, { error("no derived data here") }) {}

    private val receiving =
        object : ReceiveParts {
            override fun receiveStore(): ReceiveStore = FakeReceiveStore()

            override fun heldFiles(): HeldFiles = error("not asked")

            override fun alertFloor(): AlertFloor = error("not asked")

            override fun alertStateFile() = state

            override fun messageAlerts(): MessageAlerts = RecordedAlerts(noted, memory) {}

            override fun messageSorter() = SORTER

            override fun numberFormatter() = NoNumbers
        }

    private val noted =
        object : MessageAlerts by alerts {
            override fun replace(
                old: AlertKey,
                new: NewAlert,
                done: (com.itoolverse.sabsorted.messaging.alert.AlertEnd) -> Unit,
            ) = around { alerts.replace(old, new, done) }

            override fun post(
                alert: NewAlert,
                done: (com.itoolverse.sabsorted.messaging.alert.AlertEnd) -> Unit,
            ) = around { alerts.post(alert, done) }

            override fun update(alert: NewAlert) = around { alerts.update(alert) }
        }

    /** Giving notices their senders throws. */
    var failsSenders = false

    private val watchedPictures: PictureStore by lazy {
        object : PictureStore by pictures {
            override fun finishSenders(): Int {
                check(!failsSenders) { "made up failure" }
                return pictures.finishSenders()
            }
        }
    }

    var downloader = newDownloader()
        private set

    init {
        driver.onStep = { _, _ -> point() }
    }

    val dao get() = database.downloads()
    val decisions get() = database.dao()

    fun point() {
        if (++points == dieAt) throw Killed()
        meanwhile()
    }

    fun <T> around(call: () -> T): T {
        point()
        return call().also { point() }
    }

    private fun open() = openUser(folder.root.resolve("user.db").path, driver).also { opened += it }

    private fun newDownloader() =
        Downloader(
            DownloadParts(
                databases = databases,
                store = watched(fakeFetchedStore(tables, phone)),
                pictures = watchedPictures,
                messages = messages,
                port = watchedPort(),
                files = watched(files),
                access =
                    object : SmsAccess {
                        override fun isReady() = phone.ready
                    },
                receiving = receiving,
                choices = { choices },
                writerLock = writerLock,
                ownNumbers = { own },
                work = work,
                clock = { now },
                stored = { stored += it },
                isBeingDeleted = { it in deleting },
                lock = Mutex(),
                checks = BoundedCheck(limitMs = 10_000),
                heard = { memory.of(it) },
            ),
        )

    /** The process ends and another starts: what is on the phone stays. */
    fun restart() {
        dieAt = Int.MAX_VALUE
        database = open()
        memory = AlertMemory()
        downloader = newDownloader()
    }

    /** A notice as receiving saves it, alerted unless [isSeen] is false. */
    @Suppress("LongParameterList") // What a test may want to differ.
    fun notice(
        transactionId: String = "T1",
        location: String = PLACE,
        expiresAtMs: Long? = START_MS + 24 * 60 * MINUTE,
        isSeen: Boolean = true,
        atMs: Long = now,
        subId: Int = 1,
    ): MessageRef {
        val notice = Notice(transactionId, location, LAB_SENDER, null, subId, expiresAtMs?.div(1_000), 100)
        val ref = MessageRef(MessageKind.MMS, pictures.insertNotice(notice, atMs))
        if (isSeen) pictures.setSeen(ref, atMs / 1_000 * 1_000, true)
        return ref
    }

    /** The alert of a notice, posted as receiving posts it. */
    fun alertNotice(
        ref: MessageRef,
        atMs: Long,
        way: AlertWay = AlertWay.SOUND,
    ) = RecordedAlerts(alerts, memory) {}.post(noticeAlert(ref, atMs, way)) {}

    fun fetch(
        notice: MessageRef,
        byPerson: Boolean = false,
    ) = runBlocking { downloader.fetch(notice, byPerson) }

    fun recover() = runBlocking { downloader.recover() }

    /** A run of the job. */
    fun job(
        name: String = PICTURE_WORK,
        isLocalOnly: Boolean = name == PICTURE_LOCAL_WORK,
    ) = runBlocking { downloader.due(name, isLocalOnly) }

    /** Android writes [bytes] for [call] and says what came of it; null bytes for no file. */
    fun answer(
        bytes: ByteArray?,
        call: MmsCall = port.fetches.last(),
        isSent: Boolean = true,
        http: Int = 0,
    ) = runBlocking {
        bytes?.let { files.write(call.file, it) }
        downloader.result(call.address, MmsResult(isSent, http))
    }

    /** Android says the answer to the server went, or did not. */
    fun sent(isSent: Boolean = true) = runBlocking { downloader.result(port.answers.last().address, MmsResult(isSent)) }

    fun end(
        message: MessageRef,
        stillDue: suspend () -> Boolean = { true },
    ) = runBlocking { downloader.end(message, stillDue) }

    fun rows(): List<DownloadRow> = runBlocking { dao.all() }

    fun row() = rows().single()

    fun states(): List<DownloadState> = rows().map { it.state }

    fun all(): List<StoredMessage> = messages.all()

    fun notices() = all().filter { it.notice != null }

    fun inbox() = all().filter { it.notice == null && it.box == MessageBox.INBOX }

    fun drafts() = all().filter { it.box == MessageBox.DRAFT }

    fun fileNames() = files.named("")

    fun note(
        ref: MessageRef,
        change: MessageDecisionRow.() -> MessageDecisionRow,
    ) = runBlocking {
        val message = messages.whole("_id=${ref.id}").single()
        val prints = printsOf(message, OwnNumbers())
        val note =
            MessageDecisionRow(
                kind = ref.kind,
                providerId = ref.id,
                fingerprint = prints.fingerprint,
                exactPrint = prints.exact,
                recipe = 1,
                dateMs = message.dateMs,
                changeSeq = 0,
            )
        decisions.insertNote(note.change())
    }

    fun notesAt(ref: MessageRef) = runBlocking { decisions.notesAt(ref.kind, listOf(ref.id)) }

    /** The message is there, whole and once, the notice is gone, and nothing is left over. */
    fun assertDone(where: String = "") {
        assertEquals("$where notices", 0, notices().size)
        assertEquals("$where drafts", 0, drafts().size)
        assertEquals("$where messages", 1, inbox().size)
        assertEquals("$where files", emptyList<String>(), fileNames().filter { it.startsWith("f") })
        assertEquals("$where states", listOf(DownloadState.MMS_READY), states())
    }

    override fun close() {
        // Before the connection goes: what Room still has running would otherwise throw into a later test.
        opened.forEach { it.close() }
        disk.close()
        folder.delete()
    }
}
