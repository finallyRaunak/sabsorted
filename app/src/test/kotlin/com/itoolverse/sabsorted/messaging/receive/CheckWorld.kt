package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.sync.FakePhoneState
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
    val inHand = InHand()
    val phoneState = FakePhoneState()
    val notices = FakeHeldNotices()
    val spam = mutableSetOf<MessageRef>()
    var memory = HoldMemory()

    val access =
        object : SmsAccess {
            override fun isReady() = ready
        }
    val phone = CheckedPhone(access, phoneState, OWN_PACKAGE, { now }, { elapsed }, { 1 })

    fun missed() =
        runBlocking {
            MissedAlerts(
                this@CheckWorld,
                inHand,
                phone,
                { notices },
                { refs -> refs.filter { it in spam }.toSet() },
                memory = memory,
                unsavedWaitMs = 0,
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

    fun mms(at: Long): MessageRef =
        MessageRef(MessageKind.MMS, store.android.addMms("date" to at / 1_000, "creator" to OWN_PACKAGE, from = SENDER))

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

    override fun receiveStore() = store

    override fun heldFiles() = held

    override fun alertFloor() = floor

    override fun alertStateFile() = state

    override fun messageAlerts() = alerts

    override fun messageSorter() = sorter

    override fun numberFormatter(): NumberFormatter = NoFormat
}
