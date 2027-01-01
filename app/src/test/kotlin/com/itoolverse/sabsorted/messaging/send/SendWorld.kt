package com.itoolverse.sabsorted.messaging.send

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.db.GuardedDriver
import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.db.openUser
import com.itoolverse.sabsorted.data.fake.CrashingDriver
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.settings.NewChatSim
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeSendStore
import com.itoolverse.sabsorted.messaging.fake.FakeSmsPort
import com.itoolverse.sabsorted.messaging.fake.FakeUniqueWork
import com.itoolverse.sabsorted.messaging.fake.SentRowsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.rules.TemporaryFolder
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executor

internal const val CHAT = "+910000000001"
internal const val TEXT = "made-up text"
internal const val UNDO_MS = 5_000L

// The box as these tests use it: it has seen whatever there was when it was read.
internal fun Sender.boxRead() = drafts.boxRead()

internal suspend fun Sender.saveDraft(
    mark: Long,
    draft: DraftRow,
): Boolean {
    val recipients = draft.recipients.split('\n')
    val box = BoxText(draft.chatKey, recipients, draft.body, seen = mark)
    return drafts.save(box, mark).end == SaveEnd.SAVED
}

internal suspend fun Sender.fromBox(
    chatKey: String,
    recipients: List<String>,
    subId: Int,
) = fromBox(chatKey, recipients, subId, drafts.boxRead(), drafts.boxRead(), leaves())

/** Ends the process. An Error, so that nothing of ours takes it for a failure to handle. */
internal class Killed : Error("made-up death")

/**
 * One database in memory that outlives the process: closing does nothing, so that the next process finds what
 * was committed. A file, with a wait for the disk at each commit, is too slow for the runs here.
 */
private class MemoryDisk : SQLiteDriver {
    private var connection: SQLiteConnection? = null

    override fun open(fileName: String): SQLiteConnection {
        val kept = connection ?: BundledSQLiteDriver().open(":memory:").also { connection = it }
        // What a process that died had not committed is gone.
        runCatching { kept.execSQL("ROLLBACK") }
        return object : SQLiteConnection by kept {
            override fun close() = Unit
        }
    }

    fun close() {
        connection?.close()
    }
}

internal enum class Told { CHOOSE_SIM, UNSENT, LOST }

/** One phone: user.db, Android's store and radio, and the process that sends. */
internal class SendWorld : Closeable {
    // Only for the lock file that Room makes beside a database.
    private val folder = TemporaryFolder().apply { create() }
    private val disk = MemoryDisk()
    val driver = CrashingDriver(GuardedDriver(disk))
    val store = FakeSendStore()
    val radio = FakeSmsPort()
    private var database: UserDatabase = open()
    private val databases =
        object : OpenDatabases({ database }, { error("no derived data here") }) {
            override suspend fun <T> user(work: suspend (UserDatabase) -> T): T? =
                if (failsDatabaseCall()) null else super.user(work)
        }

    /** True for a call of user.db that is to fail. */
    var failsDatabaseCall: () -> Boolean = { false }
    var choicesFail = false
    var newChatSim = NewChatSim.PHONE_DEFAULT

    /** A write of the file of copied drafts throws while this is true. */
    var failsFiles = false

    /** Set, writes of that file succeed that many times and then fail. */
    var failsFilesAfter: Int? = null

    /** The next writes of that file fail, this many of them. */
    var failsNextFiles = 0

    /** The process ends at this write of that file, counted from 1. */
    var diesAtFileWrite = 0

    private val files =
        object : SafeFiles() {
            override fun write(
                file: File,
                text: String,
            ) {
                point()
                if (diesAtFileWrite > 0 && --diesAtFileWrite == 0) {
                    dieAt = points
                    throw Killed()
                }
                if (failsNextFiles > 0) {
                    failsNextFiles--
                    error("made up failure")
                }
                check(!failsFiles && failsFilesAfter != 0) { "made up failure" }
                failsFilesAfter = failsFilesAfter?.dec()
                super.write(file, text)
            }

            override fun sync(path: File) = Unit
        }
    var failsFileReads = false

    /** How a number is keyed; in these tests the key of a chat is its number until this is changed. */
    var keyRule: (String) -> String = { it }

    /** The SIMs that numbers were keyed for. */
    val keyedFor = mutableListOf<Int?>()

    /** The country of each SIM, by subscription id. */
    var countries = emptyMap<Int, String>()

    /** Asking the country of a SIM throws. */
    var failsCountries = false

    /** The numbers are in local form: no key without the country of a SIM. */
    var isKeyOfASim = false

    private val keys =
        object : DraftKeys {
            override suspend fun countryOfSim(subId: Int?): String? {
                check(!failsCountries) { "made up failure" }
                return countries[subId]
            }

            override suspend fun chatKey(
                address: String,
                subId: Int?,
            ): String {
                keyedFor += subId
                return keyRule(address)
            }

            override suspend fun chatKeyNow(recipients: List<String>) =
                if (isKeyOfASim) null else recipients.map(keyRule).sorted().joinToString(",")

            override suspend fun chatKeyOn(
                recipients: List<String>,
                subId: Int?,
            ) = recipients.map(keyRule).sorted().joinToString(",")
        }

    /** Every file of the folder but the database, as one text. */
    fun filesText() =
        folder.root
            .listFiles()
            .orEmpty()
            .filterNot { it.name.startsWith("user.db") }
            .joinToString("\n") { it.name + "\n" + it.readText() }

    val lock = Mutex()
    val folderRoot: File get() = folder.root

    var undoMs = 0L
    var reports = false
    var now = 1_000_000L
    var timers = mutableListOf<Pair<Long, suspend () -> Unit>>()

    /** Keeps each wait for [fire]; a test may put the app's own timer in its place. */
    var undoTimer = UndoTimer { delayMs, work -> timers += delayMs to work }
    val handedOverSeen = mutableListOf<Long>()
    var isSettled = false

    /** Counts the places where the process can end; it ends at [dieAt]. */
    var points = 0
        private set
    var dieAt = Int.MAX_VALUE

    val isDead get() = points >= dieAt

    private val port =
        object : SmsPort by radio {
            override fun parts(
                text: String,
                subId: Int,
            ): List<String> = radio.parts(text, subId).also { atParts() }

            override fun send(
                address: String,
                parts: List<String>,
                subId: Int,
                sent: List<ResultAddress>,
                delivered: List<ResultAddress>?,
            ) {
                point()
                atSend()
                radio.send(address, parts, subId, sent, delivered)
                point()
            }
        }

    val work = FakeUniqueWork()

    /** Run once the text is divided: after every check of a send, before its commit. */
    var atParts: () -> Unit = {}

    /** Run as Android is about to be called. */
    var atSend: () -> Unit = {}

    private val watched =
        object : SendWatch {
            override suspend fun watch(sendId: Long) {
                watch?.watch(sendId)
            }

            override suspend fun watchSending() {
                watch?.watchSending()
            }

            override fun retrying(sendId: Long) {
                watch?.retrying(sendId)
            }

            override suspend fun look() {
                watch?.look()
            }
        }

    /** Where the calls of WorkManager run. */
    var waitRunsOn = Executor { it.run() }
    var book = newBook()
        private set

    /** As the app wires the sender: the files of a forgotten picture message, and this phone's numbers. */
    var deleteFiles: (SendRow) -> Unit = {}
    var ownNumbers = OwnNumbers()

    /** Where the sender reads picture messages, once there are some. */
    var pictureMessages: MessageStore? = null

    private val sentMessages =
        object : MessageStore by SentRowsStore(store) {
            private val sent = SentRowsStore(store)

            override suspend fun read(refs: Collection<MessageRef>) =
                pictureMessages?.takeIf { refs.any { it.kind == MessageKind.MMS } }?.read(refs) ?: sent.read(refs)
        }

    /** What moves the rows of picture messages. */
    var pictureBoxes: PictureBoxes? = null

    val recorder: ResultRecorder get() = results

    private val results: ResultRecorder =
        object : ResultRecorder {
            override suspend fun result(
                address: ResultAddress,
                code: Int,
                error: Int?,
            ) = book.result(address, code, error)

            override suspend fun delivery(
                address: ResultAddress,
                status: Int,
            ) = book.delivery(address, status)

            override fun handingOver() = book.handingOver()

            override suspend fun notHandedOver() = book.notHandedOver()

            override suspend fun handedOver(sendId: Long) {
                handedOverSeen += sendId
                book.handedOver(sendId)
            }

            override suspend fun bringUpToDate(sendId: Long) = book.bringUpToDate(sendId)

            override fun holdsSuccess(sendId: Long) = book.holdsSuccess(sendId)

            override suspend fun settle() {
                isSettled = true
                book.settle()
            }
        }

    var sender = newSender()
        private set

    init {
        driver.onStep = { _, _ -> point() }
        store.beforeCall = { point() }
    }

    /** Whether each "not sent" was told as sure. */
    val sureness = mutableListOf<Boolean>()

    /** What the person was told of a quick reply. */
    val told = mutableListOf<Told>()

    val draftKeys: DraftKeys get() = keys

    /** A journal over the files of this phone, as a new process opens it. */
    fun journal(
        name: String,
        keptMs: Long = 3_600_000L,
    ) = ReplyJournal(folder.root, DraftNotes(folder.root, files), files, name, keptMs) { now }

    /** Told of the sends, as the alerts of the app are. */
    var watch: SendWatch? = null

    fun newFailedSends(
        alerts: MessageAlerts,
        isChatOnScreen: (String) -> Boolean = { false },
    ) = FailedSends(databases, alerts, folder.root, files, isChatOnScreen) { now }.also { watch = it }

    fun openReplies() = OpenReplies(folder.root, files) { now }

    fun newQuickReply(
        replies: ReplySends = sender.replies,
        isReduced: () -> Boolean = { false },
    ) = QuickReply(
        replies = replies,
        sims = radio::sims,
        keys = keys,
        journal = ReplyJournal(folder.root, DraftNotes(folder.root, files), files) { now },
        notices = notices,
        isReduced = isReduced,
    )

    private val notices =
        object : ReplyNotices {
            override suspend fun chooseSim(
                chatKey: String,
                sendId: Long?,
            ) = tell(Told.CHOOSE_SIM)

            override suspend fun unsent(
                chatKey: String?,
                sendId: Long?,
                isSure: Boolean,
            ) = tell(Told.UNSENT).also { sureness += isSure }

            override fun lost(chatKey: String?) = tell(Told.LOST)

            private fun tell(what: Told) {
                point()
                told += what
                point()
            }
        }

    val dao get() = database.sends()
    val databasesThere get() = databases

    /** What goes on beside the process at any of its places. */
    var meanwhile: () -> Unit = {}

    fun point() {
        // Everything after that point fails too: what catches the end of the process does not carry on.
        if (++points >= dieAt) throw Killed()
        meanwhile()
    }

    private fun open() = openUser(folder.root.resolve("user.db").path, driver)

    private fun newBook() =
        ResultBook(
            databases = databases,
            store = store,
            messages = SentRowsStore(store),
            bootCount = radio::bootCount,
            elapsedMs = radio::elapsedMs,
            uptimeMs = radio::uptimeMs,
            wait = ResultWait(work) { waitRunsOn.execute(it) },
            clock = { now },
            io = Dispatchers.Unconfined,
            lock = lock,
            pictures = PictureBoxes { pictureBoxes?.isInItsBox(it) == true },
            failures = watched,
        )

    private fun newSender() =
        Sender(
            databases = databases,
            store = store,
            messages = sentMessages,
            port = port,
            access =
                object : SmsAccess {
                    override fun isReady() = store.hasAccess
                },
            results = results,
            choices = {
                check(!choicesFail) { "made up failure" }
                SendChoices(undoMs, reports, newChatSim)
            },
            timer = { delayMs, work -> undoTimer.start(delayMs, work) },
            clock = { now },
            io = Dispatchers.Unconfined,
            notes =
                DraftNotes(folder.root, files) {
                    check(!failsFileReads) { "made up failure" }
                    it.readText()
                },
            draftKeys = keys,
            lock = lock,
            ownNumbers = { ownNumbers },
            deleteFiles = { deleteFiles(it) },
        )

    /** The process ends and another starts over the same files and phone. */
    fun restart() {
        dieAt = Int.MAX_VALUE
        // A process does not start in the millisecond the last one ended in.
        now += 1_000
        database.close()
        database = open()
        timers = mutableListOf()
        book = newBook()
        sender = newSender()
    }

    fun draft(
        text: String = TEXT,
        chat: String = CHAT,
    ) = runBlocking {
        sender.saveDraft(sender.boxRead(), draftRow(text, chat))
    }

    fun draftRow(
        text: String,
        chat: String = CHAT,
    ) = DraftRow(chat, chat, text, updatedAt = now)

    fun draftText(chat: String = CHAT) = runBlocking { dao.draft(chat)?.body }

    /** The next call of user.db fails. */
    fun failNextDatabaseCall() {
        failsDatabaseCall = { true.also { failsDatabaseCall = { false } } }
    }

    /** Android's answer for every part of the hand-over [index]; each of [codes] is one part's. */
    fun answer(
        index: Int,
        vararg codes: Int,
    ) = runBlocking {
        val handOver = radio.handOvers[index]
        handOver.sent.forEachIndexed { part, address ->
            sender.result(address, codes.getOrElse(part) { codes.last() }, null)
        }
    }

    fun report(
        index: Int,
        status: Int,
    ) = runBlocking {
        radio.handOvers[index]
            .delivered
            .orEmpty()
            .forEach { sender.delivery(it, status) }
    }

    fun operationStates() = runBlocking { sends().map { dao.operation(it.operationId)?.state } }

    /** Running time passes and the job runs. */
    fun waitRunsOut(passedMs: Long = RESULT_WAIT_MS) {
        radio.elapsed += passedMs
        runBlocking { results.settle() }
    }

    fun sends(): List<SendRow> = runBlocking { dao.unsettled(SendState.entries, emptyList()) }

    fun states() = sends().map { it.state }

    fun boxes() = store.rows.values.map { it.box }

    /** The time passes and the undo timer fires. */
    fun fire(lateMs: Long = 0) {
        val (delayMs, work) = timers.removeAt(0)
        radio.elapsed += delayMs + lateMs
        runBlocking { work() }
    }

    /** The statement starting with [start] fails the [times]th time it runs. */
    fun failStatement(
        start: String,
        times: Int,
    ) {
        var seen = 0
        driver.onStep = { _, sql ->
            if (sql.startsWith(start) && ++seen == times) {
                throw SQLiteException("Error code: 13, message: made-up full disk")
            }
        }
    }

    override fun close() {
        database.close()
        disk.close()
        folder.delete()
    }
}
