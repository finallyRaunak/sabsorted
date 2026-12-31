// A phone whose processes can end at any step while a picture notice is received, announced again and fetched.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.store.AndroidPictureStore
import com.itoolverse.sabsorted.data.store.AndroidReceiveStore
import com.itoolverse.sabsorted.data.store.FetchedContent
import com.itoolverse.sabsorted.data.store.FetchedPart
import com.itoolverse.sabsorted.data.store.NoticeOrigin
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.PictureTables
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.messaging.fake.FakeFetchedTables
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveStore
import com.itoolverse.sabsorted.messaging.fake.MadePhone
import com.itoolverse.sabsorted.messaging.fake.fakeFetchedStore
import com.itoolverse.sabsorted.messaging.receive.BoundedCheck
import com.itoolverse.sabsorted.messaging.receive.CheckedPhone
import com.itoolverse.sabsorted.messaging.receive.Ended
import com.itoolverse.sabsorted.messaging.receive.HeldMessage
import com.itoolverse.sabsorted.messaging.receive.HoldMemory
import com.itoolverse.sabsorted.messaging.receive.HoldRetry
import com.itoolverse.sabsorted.messaging.receive.MissedAlerts
import com.itoolverse.sabsorted.messaging.receive.NOW
import com.itoolverse.sabsorted.messaging.receive.OWN_PACKAGE
import com.itoolverse.sabsorted.messaging.receive.ReceivingHarness
import com.itoolverse.sabsorted.messaging.receive.StoredSeenMarks
import com.itoolverse.sabsorted.messaging.receive.textReader
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID

private const val RESERVE_BYTES = 8 * 1024
private val CHECKS = BoundedCheck(limitMs = 10_000)

/** [LAB_NOTICE] with another transaction id; its content location is the same. */
internal fun noticeBytes(id: Char = 'T') = LAB_NOTICE.copyOf().also { it[4] = id.code.toByte() }

internal class NoticeWorld(
    private val folder: File,
) {
    /** Steps left before the process ends; -1 while none is to. */
    var stepsLeft = -1
    var deaths = 0
        private set

    /** How often a row of a notice was asked of Android's store. */
    var inserts = 0
        private set
    var failsInserts = false
    val store = FakeReceiveStore()
    val android get() = store.android
    private var now = NOW
    private val madePhone = MadePhone().also { it.nowSeconds = NOW / 1_000 }

    private val access =
        object : SmsAccess {
            override fun isReady() = true
        }

    private val tables: PictureTables =
        object : PictureTables by store.android.pictureTables {
            override fun insertNotice(values: Map<String, Any>): Long {
                step()
                inserts++
                return if (failsInserts) 0 else store.android.pictureTables.insertNotice(values)
            }

            override fun insertAddress(
                mmsId: Long,
                values: Map<String, Any>,
            ): Long = step().let { store.android.pictureTables.insertAddress(mmsId, values) }
        }

    val pictures: PictureStore =
        AndroidPictureStore(access, tables, AndroidReceiveStore(access, store.android.tables), { now }, OWN_PACKAGE)

    private val fetched = fakeFetchedStore(FakeFetchedTables(store.android), madePhone)

    private val gone = mutableListOf<ReceivingHarness>()

    var process = newProcess()
        private set

    val notices get() = Notices({ pictures }, { process.heldFiles() })

    private fun step() {
        if (stepsLeft == 0) throw Ended()
        if (stepsLeft > 0) stepsLeft--
    }

    private fun newProcess(): ReceivingHarness {
        // No wait for the disk, a small reserve and one sorter: thousands of processes are made.
        val harness = ReceivingHarness(folder, RESERVE_BYTES, store, CHECKS, SORTER)
        harness.disk.isFast = true
        harness.clock = now
        harness.alerts.marks =
            StoredSeenMarks(store, harness.heldFiles()) { ref, date, seen ->
                step()
                pictures.setSeen(ref, date, seen)
            }
        gone.lastOrNull()?.let { harness.alerts.listed.addAll(it.alerts.listed) }
        harness.onStep = { step() }
        return harness
    }

    fun restart() {
        stepsLeft = -1
        gone += process
        now += 1_000
        process = newProcess()
    }

    private fun inProcess(work: ReceivingHarness.() -> Unit) {
        try {
            process.work()
        } catch (expected: Ended) {
            // Ended.
        }
        if (stepsLeft == 0) {
            deaths++
            restart()
        }
    }

    fun deliver(
        bytes: ByteArray = noticeBytes(),
        subId: Int? = 2,
    ) = inProcess { receiver.notice({ notices }, bytes, subId, inHand.take()) }

    fun announce(
        bytes: ByteArray = noticeBytes(),
        subId: Int? = 2,
        role: () -> Boolean = { true },
    ) = inProcess { NoticeSecondChance(receiver, { notices }, role).announced(bytes, subId, inHand.take()) }

    /** What a start does for what is held and what was never alerted. */
    fun start() =
        inProcess {
            val memory = HoldMemory()
            HoldRetry(this, receiver, inHand, { notices }, textReader, 7, access, memory).run()
            val phone = CheckedPhone(access, phoneState, OWN_PACKAGE, { now }, { 1_000 }, { 1 })
            runBlocking {
                MissedAlerts(
                    this@inProcess,
                    inHand,
                    phone,
                    { notices },
                    { emptyMap() },
                    memory = memory,
                    unsavedWaitMs = 0,
                ).run()
            }
        }

    private val phoneState = FakePhoneState().also { state -> runBlocking { state.update { it.copy(hadRole = true) } } }

    /** Every waiting notice is fetched and its message written, as the download does, and the notice removed. */
    fun fetch() {
        val waiting = (fetched.notices() as StoreAnswer.Rows).value
        waiting.forEach { notice ->
            val part = FetchedPart("text/plain", "made up".toByteArray(), "made up")
            val content =
                FetchedContent(
                    notice.sender,
                    to = emptyList(),
                    cc = emptyList(),
                    subject = null,
                    notice.dateSeconds,
                    sentAtSeconds = null,
                    notice.subId,
                    listOf(part),
                    chat = setOfNotNull(notice.sender),
                    origin = NoticeOrigin(notice.transactionId, notice.contentLocation),
                )
            runBlocking { FetchedWriter(fetched).write(content, UUID.randomUUID().toString(), notice.isSeen) {} }
            check(fetched.deleteNotice(notice))
        }
    }

    private fun rows(type: Int) = android.query("SELECT _id FROM pdu WHERE m_type=$type AND msg_box=1").size

    val waiting get() = rows(130)
    val messages get() = rows(132)
    val held get() = process.held.list().filter { it.message is HeldMessage.Notice && !it.isStored }

    /** The notice, wherever it is now. */
    val copies get() = waiting + held.size + messages

    val sounds get() = (gone + process).flatMap { it.alerts.sounds }
    val posted get() = (gone + process).flatMap { it.alerts.posted }
}
