package com.itoolverse.sabsorted.messaging.send

import androidx.sqlite.SQLiteException
import com.itoolverse.sabsorted.data.db.openUser
import com.itoolverse.sabsorted.data.fake.CrashingDriver
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.messaging.fake.FakeSendStore
import com.itoolverse.sabsorted.messaging.fake.FakeSmsPort
import com.itoolverse.sabsorted.messaging.fake.SentRowsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.rules.TemporaryFolder
import java.io.Closeable

internal const val CHAT = "+910000000001"
internal const val TEXT = "made-up text"
internal const val UNDO_MS = 5_000L

/** Ends the process. An Error, so that nothing of ours takes it for a failure to handle. */
internal class Killed : Error("made-up death")

/** One phone: user.db on a file, Android's store and radio, and the process that sends. */
internal class SendWorld : Closeable {
    private val folder = TemporaryFolder().apply { create() }
    val driver = CrashingDriver()
    val store = FakeSendStore()
    val radio = FakeSmsPort()
    private var database: UserDatabase = open()
    private val databases = OpenDatabases({ database }, { error("no derived data here") })

    var undoMs = 0L
    var reports = false
    var now = 1_000_000L
    var timers = mutableListOf<Pair<Long, suspend () -> Unit>>()
    val handedOverSeen = mutableListOf<Long>()
    var isSettled = false

    /** Counts the places where the process can end; it ends at [dieAt]. */
    var points = 0
        private set
    var dieAt = Int.MAX_VALUE

    private val port =
        object : SmsPort by radio {
            override fun send(
                address: String,
                parts: List<String>,
                subId: Int,
                sent: List<ResultAddress>,
                delivered: List<ResultAddress>?,
            ) {
                point()
                radio.send(address, parts, subId, sent, delivered)
                point()
            }
        }

    private val results =
        object : ResultRecorder by NoResults {
            override suspend fun handedOver(sendId: Long) {
                handedOverSeen += sendId
            }

            override suspend fun settle() {
                isSettled = true
            }
        }

    var sender = newSender()
        private set

    init {
        driver.onStep = { _, _ -> point() }
        store.beforeCall = { point() }
    }

    val dao get() = database.sends()
    val databasesThere get() = databases

    fun point() {
        if (++points == dieAt) throw Killed()
    }

    private fun open() = openUser(folder.root.resolve("user.db").path, driver)

    private fun newSender() =
        Sender(
            databases = databases,
            store = store,
            messages = SentRowsStore(store),
            port = port,
            access =
                object : SmsAccess {
                    override fun isReady() = store.hasAccess
                },
            results = results,
            choices = { SendChoices(undoMs, reports) },
            timer = { delayMs, work -> timers += delayMs to work },
            clock = { now },
            io = Dispatchers.Unconfined,
        )

    /** The process ends and another starts over the same files and phone. */
    fun restart() {
        dieAt = Int.MAX_VALUE
        database.close()
        database = open()
        timers = mutableListOf()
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
        folder.delete()
    }
}
