package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.messaging.alert.AlertStateFile
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeAlertStateFile
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveStore
import com.itoolverse.sabsorted.messaging.hand.InHand
import com.itoolverse.sabsorted.parser.MessageSorter
import java.io.File
import java.io.IOException

internal const val NOW = 1_800_000_000_000L
internal const val SENDER = "+91 00000 12345"

/** A part is written as "sender|text"; "bad" cannot be read. */
internal val textReader =
    PduReader { pdu, _ ->
        val text = String(pdu)
        if (text == "bad") {
            null
        } else {
            SmsPart(text.substringBefore('|'), text.substringAfter('|'), NOW - 1_000)
        }
    }

internal fun delivery(vararg parts: String) = IncomingSms(parts.map { it.toByteArray() }, "3gpp", 1)

internal fun sms(
    body: String,
    sender: String = SENDER,
) = delivery("$sender|$body")

private object NoNumbers : NumberFormatter {
    override fun toE164(
        number: String,
        countryIso: String,
    ): String? = null
}

/** A disk that takes no new file. */
internal class FullDisk : SafeFiles() {
    var isFull = false

    override fun write(
        file: File,
        text: String,
    ) {
        if (isFull) throw IOException("full")
        super.write(file, text)
    }
}

/** A receiver over fakes and real files in [folder]. A name in [broken] makes that step throw. */
internal class ReceivingHarness(
    folder: File,
    reserveSize: Int = 256 * 1024,
) : ReceiveParts {
    val broken = mutableSetOf<String>()
    val events = mutableListOf<String>()
    val store = FakeReceiveStore()
    val disk = FullDisk()
    val reserve = ReserveFile(File(folder, "reserve"), reserveSize).also { it.prepare() }
    val held = StoredHeldFiles(File(folder, "incoming_hold"), reserve, appVersion = 7, files = disk)
    val floor = FileAlertFloor(File(folder, "floor"), clock = { NOW })
    val state = FakeAlertStateFile()
    val alerts = FakeMessageAlerts()
    val inHand = InHand()
    var clock = NOW
    private val sorter = MessageSorter()

    init {
        alerts.marks = StoredSeenMarks(store, held) { _, _, _ -> false }
        alerts.onPost = { events.add("post") }
        store.onCall = {
            events.add(it)
            check(it !in broken)
        }
    }

    val receiver =
        Receiver(
            parts = this,
            reader = { pdu, format ->
                check("read" !in broken)
                textReader.read(pdu, format)
            },
            afterReceive = {
                check("after" !in broken)
                AfterReceive { events.add("sorted") }
            },
            elapsed = { 5L },
            arrivals = ArrivalClock { clock },
        )

    fun deliver(raw: IncomingSms) = receiver.deliver(raw, inHand.take())

    val isAnyInHand get() = !inHand.awaitEmptyElsewhere()

    private fun InHand.awaitEmptyElsewhere(): Boolean {
        var empty = false
        val other = Thread { empty = awaitEmpty(0) }
        other.start()
        other.join()
        return empty
    }

    private fun <T> part(
        name: String,
        value: T,
    ): T {
        check(name !in broken)
        return value
    }

    override fun receiveStore(): ReceiveStore = part("store", store)

    override fun heldFiles(): HeldFiles = part("held", held)

    override fun alertFloor(): AlertFloor = part("floor", floor)

    override fun alertStateFile(): AlertStateFile = part("state", state)

    override fun messageAlerts(): MessageAlerts = part("alerts", alerts)

    override fun messageSorter(): MessageSorter = part("sorter", sorter)

    override fun numberFormatter(): NumberFormatter = part("formatter", NoNumbers)
}
