package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.model.MessageRef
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
        if (text.startsWith("bad")) {
            null
        } else {
            // A text that ends in "~" is one the network gave no time.
            val sentAt = if (text.endsWith('~')) 0 else NOW - 1_000
            SmsPart(text.substringBefore('|'), text.substringAfter('|'), sentAt)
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

/** A disk that takes no new file, or does not confirm a folder. */
internal class FullDisk : SafeFiles() {
    var isFull = false

    /** What is beside a row cannot be written, everything else can. */
    var isBesideRefused = false
    var isDeleteRefused = false

    /** No wait for the disk, for a test that writes thousands of files. */
    var isFast = false
    var isFolderUnconfirmed = false

    /** This one folder alone is not confirmed. */
    var unconfirmed: File? = null

    override fun sync(path: File) {
        if (isFolderUnconfirmed || path.absoluteFile == unconfirmed?.absoluteFile) throw IOException("folder")
        if (!isFast) super.sync(path)
    }

    override fun write(
        file: File,
        text: String,
    ) {
        if (isFull || (isBesideRefused && ".beside" in file.name)) throw IOException("full")
        if (isFast) file.writeText(text) else super.write(file, text)
    }

    override fun delete(file: File) {
        if (isDeleteRefused && file.name.endsWith(".held")) throw IOException("delete")
        super.delete(file)
    }
}

/** A receiver over fakes and real files in [folder]. A name in [broken] makes that step throw. */
internal class ReceivingHarness(
    folder: File,
    reserveSize: Int = 256 * 1024,
    val store: FakeReceiveStore = FakeReceiveStore(),
    private val checks: BoundedCheck = BoundedCheck(),
    private val sorter: MessageSorter = MessageSorter(),
) : ReceiveParts {
    val broken = mutableSetOf<String>()
    val events = mutableListOf<String>()

    /** Called before a step goes on, on the thread that takes it. */
    var onStep: (String) -> Unit = {}

    /** Called once what is held has been listed. */
    var afterList: () -> Unit = {}

    /** Marks as tried and as in the store that could not be written, each file's once. */
    val failedMarks = mutableSetOf<String>()
    var isReserveUnreadable = false
    val disk = FullDisk()
    val reserve =
        ReserveFile(File(folder, "reserve"), reserveSize) {
            if (isReserveUnreadable) throw IOException("read")
            it.readBytes()
        }.also { it.prepare() }
    val held = StoredHeldFiles(File(folder, "incoming_hold"), reserve, appVersion = 7, files = disk)
    val floor = FileAlertFloor(File(folder, "floor"), clock = { NOW })
    val state = FakeAlertStateFile()
    val alerts = FakeMessageAlerts()
    val inHand = InHand()
    var clock = NOW
    val followed = mutableListOf<MessageRef?>()

    private fun note(step: String) {
        events.add(step)
        onStep(step)
    }

    private val notedFloor =
        object : AlertFloor by floor {
            override fun lowerTo(ms: Long) {
                note("lowerTo")
                floor.lowerTo(ms)
            }
        }

    private val notedHeld =
        object : HeldFiles by held {
            override fun hold(message: HeldMessage): String? {
                note("hold")
                return held.hold(message)
            }

            override fun markAlerted(
                id: String,
                alerted: Boolean,
            ): Boolean {
                note("markAlerted")
                return held.markAlerted(id, alerted)
            }

            override fun list(): List<HeldFile> = held.list().also { afterList() }

            override fun markTried(id: String): Boolean {
                note("markTried")
                return held.markTried(id).also { if (!it) failedMarks.add("tried $id") }
            }

            override fun markStored(id: String): Boolean {
                note("markStored")
                return held.markStored(id).also { if (!it) failedMarks.add("stored $id") }
            }

            override fun keepBeside(
                ref: MessageRef,
                dateMs: Long,
                raw: HeldMessage,
            ): Boolean {
                note("keepBeside")
                return held.keepBeside(ref, dateMs, raw)
            }

            override fun delete(id: String): Boolean {
                note("delete")
                return held.delete(id)
            }
        }

    init {
        alerts.marks = StoredSeenMarks(store, notedHeld) { _, _, _ -> false }
        alerts.onPost = { note("post") }
        store.onCall = {
            note(it)
            check(it !in broken)
        }
    }

    var receiver = newReceiver()
        private set

    /** Whether the app has the SMS role, as the receiver of the second announcement asks. */
    var role: () -> Boolean = { true }

    /** As a new process finds the phone: the store and the files are there, what was in memory is not. */
    fun restart() {
        receiver = newReceiver()
    }

    private fun newReceiver() =
        Receiver(
            parts = this,
            reader = { pdu, format ->
                check("read" !in broken)
                textReader.read(pdu, format)
            },
            afterReceive = {
                check("after" !in broken)
                AfterReceive {
                    note("sorted")
                    followed.add(it)
                }
            },
            elapsed = { 5L },
            memory = ReceiveMemory(ArrivalClock { clock }, Deliveries()),
            checks = checks,
        )

    fun announce(raw: IncomingSms) = SecondChance(this, receiver) { role() }.announced(raw, inHand.take())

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
        onStep(name)
        return value
    }

    override fun receiveStore(): ReceiveStore = part("store", store)

    override fun heldFiles(): HeldFiles = part("held", notedHeld)

    override fun alertFloor(): AlertFloor = part("floor", notedFloor)

    override fun alertStateFile(): AlertStateFile = part("state", state)

    override fun messageAlerts(): MessageAlerts = part("alerts", alerts)

    override fun messageSorter(): MessageSorter = part("sorter", sorter)

    override fun numberFormatter(): NumberFormatter = part("formatter", NoNumbers)
}
