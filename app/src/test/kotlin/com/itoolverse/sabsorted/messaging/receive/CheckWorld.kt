package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeAlertFloor
import com.itoolverse.sabsorted.messaging.fake.FakeAlertStateFile
import com.itoolverse.sabsorted.messaging.fake.FakeHeldFiles
import com.itoolverse.sabsorted.messaging.fake.FakeHeldNotices
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveStore
import com.itoolverse.sabsorted.messaging.hand.InHand
import com.itoolverse.sabsorted.parser.MessageSorter
import kotlinx.coroutines.runBlocking

internal const val HOUR_MS = 3_600_000L
internal const val OWN_PACKAGE = "com.itoolverse.sabsorted"
internal const val OTP = "123456 is your OTP for login. Do not share it."

private object NoFormat : NumberFormatter {
    override fun toE164(
        number: String,
        countryIso: String,
    ): String? = null
}

/** A phone for the checks: the store on an SQLite in memory, everything else in memory. */
internal class CheckWorld(
    private val sorter: MessageSorter = MessageSorter(),
) : ReceiveParts {
    var now = NOW
    var elapsed = 1_000L
    var ready = true
    val store = FakeReceiveStore()
    val held = FakeHeldFiles()
    val floor = FakeAlertFloor { now }
    val state = FakeAlertStateFile()
    val alerts = FakeMessageAlerts(StoredSeenMarks(store, held) { ref, date, seen -> store.setSeen(ref, date, seen) })

    /** A new process has a new one. */
    var inHand = InHand()
    val phoneState = FakePhoneState()
    val notices = FakeHeldNotices()
    val spam = mutableSetOf<MessageRef>()

    /** What rows say, by message and date. */
    val marks = mutableMapOf<Pair<MessageRef, Long>, SortedAs>()

    fun sortedAs(messages: Map<MessageRef, Long>) =
        messages
            .mapNotNull { (ref, date) ->
                val says = marks[ref to date] ?: SortedAs(isSpam = true).takeIf { ref in spam }
                says?.let { ref to it }
            }.toMap()

    var memory = HoldMemory()

    /** What the checks alert with; [alerts] unless a test wants the poster itself. */
    var poster: MessageAlerts? = null

    /** The sender of each SMS row, by id, for a full read. */
    val senders
        get() =
            buildMap {
                store.android.tables
                    .messages(MessageKind.SMS)
                    .open(arrayOf("_id", "address"), null, null)
                    .use { while (it.next()) put(it.row.number("_id"), it.row.text("address")) }
            }

    val access =
        object : SmsAccess {
            override fun isReady() = ready
        }
    val phone = CheckedPhone(access, phoneState, OWN_PACKAGE, { now }, { elapsed }, { 1 })

    /** What a full read of the store gives. */
    val stored = mutableListOf<StoredMessage>()

    /** What happens when a full read is asked for. */
    var whileReading: () -> Unit = {}

    /** The look-up of what is in Spam fails. */
    var isSpamUnknown = false

    /** How long a full read is waited for. */
    var readWaitMs = 2_000L

    /** What happens to the store while the rows are looked up. */
    var whileSorting: () -> Unit = {}

    /** The app has not yet been the SMS app before this check. */
    var isTrueFirstTime = false

    fun missed() =
        runBlocking {
            if (!isTrueFirstTime) phoneState.update { it.copy(hadRole = true) }
            MissedAlerts(
                this@CheckWorld,
                inHand,
                phone,
                { notices },
                { messages ->
                    whileSorting()
                    check(!isSpamUnknown) { "made-up failure" }
                    sortedAs(messages)
                },
                memory = memory,
                unsavedWaitMs = 0,
                readWaitMs = readWaitMs,
                read = { asked ->
                    whileReading()
                    stored.filter { it.ref in asked }
                },
            ).run()
        }

    fun set(change: PhoneState.() -> PhoneState) = runBlocking { phoneState.update { it.change() } }

    @Suppress("LongParameterList") // The columns a test sets.
    fun sms(
        body: String = "hello",
        at: Long = now - 1_000,
        sentAt: Long = at - 500,
        creator: String? = OWN_PACKAGE,
        sender: String = SENDER,
        seen: Int = 0,
        read: Int = 0,
    ): MessageRef {
        val id =
            store.android.addSms(
                "address" to sender,
                "body" to body,
                "date" to at,
                "date_sent" to sentAt,
                "creator" to creator,
                "seen" to seen,
                "read" to read,
            )
        return MessageRef(MessageKind.SMS, id)
    }

    fun mms(
        at: Long,
        from: String = SENDER,
    ): MessageRef =
        MessageRef(MessageKind.MMS, store.android.addMms("date" to at / 1_000, "creator" to OWN_PACKAGE, from = from))

    fun heldSms(
        body: String = "held",
        at: Long = now - 1_000,
    ) = held.hold(
        HeldMessage.Sms(
            com.itoolverse.sabsorted.data.store
                .NewSms(SENDER, body, at, at - 500, 1),
        ),
    )!!

    val alerted get() = alerts.posted.map { it.key.tag }

    // Read for the test itself, also while the app cannot.
    private fun smsBodies(): Map<Long, String> =
        buildMap {
            val fails = store.android.failsSmsQueries
            store.android.failsSmsQueries = false
            store.android.tables
                .messages(MessageKind.SMS)
                .open(arrayOf("_id", "body"), null, null)
                .use { while (it.next()) put(it.row.number("_id") ?: 0, it.row.text("body").orEmpty()) }
            store.android.failsSmsQueries = fails
        }

    fun storedBodies() = smsBodies().values.toSet()

    fun heldBodies() = held.list().mapNotNull { (it.message as? HeldMessage.Sms)?.sms?.body }.toSet()

    fun bodyOf(key: AlertKey.Row) = smsBodies()[key.ref.id].takeIf { key.ref.kind == MessageKind.SMS }

    fun highestSms(): Long =
        (store.android.tables.messages(MessageKind.SMS))
            .open(arrayOf("_id"), null, "_id DESC")
            .use { if (it.next()) it.row.number("_id") ?: 0 else 0 }

    override fun receiveStore() = store

    override fun heldFiles() = held

    override fun alertFloor() = floor

    override fun alertStateFile() = state

    override fun messageAlerts() = poster ?: alerts

    override fun messageSorter() = sorter

    override fun numberFormatter(): NumberFormatter = NoFormat
}
