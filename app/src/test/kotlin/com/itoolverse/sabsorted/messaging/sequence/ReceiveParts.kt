// What a received message goes through, and the alerts round the poster, as ReceiveModule, AlertModule and
// AlertSet build them.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.store.AndroidPictureStore
import com.itoolverse.sabsorted.data.store.AndroidReceiveStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertSettling
import com.itoolverse.sabsorted.messaging.alert.AlertStateFile
import com.itoolverse.sabsorted.messaging.alert.AutoCopyingAlerts
import com.itoolverse.sabsorted.messaging.alert.CheckedPoster
import com.itoolverse.sabsorted.messaging.alert.CodeClipboard
import com.itoolverse.sabsorted.messaging.alert.CopyCode
import com.itoolverse.sabsorted.messaging.alert.CopyNotices
import com.itoolverse.sabsorted.messaging.alert.HeldAlertState
import com.itoolverse.sabsorted.messaging.alert.KeyedChatGroups
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.NewestAlerts
import com.itoolverse.sabsorted.messaging.alert.ShownAlerts
import com.itoolverse.sabsorted.messaging.alert.StoredAlertStateFile
import com.itoolverse.sabsorted.messaging.alert.StoredSummaryFile
import com.itoolverse.sabsorted.messaging.alert.privacy
import com.itoolverse.sabsorted.messaging.hand.EndRecordFile
import com.itoolverse.sabsorted.messaging.hand.InHand
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import com.itoolverse.sabsorted.messaging.receive.AlertFloor
import com.itoolverse.sabsorted.messaging.receive.AlertMemory
import com.itoolverse.sabsorted.messaging.receive.FileAlertFloor
import com.itoolverse.sabsorted.messaging.receive.HeldFiles
import com.itoolverse.sabsorted.messaging.receive.IncomingSms
import com.itoolverse.sabsorted.messaging.receive.PduReader
import com.itoolverse.sabsorted.messaging.receive.RecordedAlerts
import com.itoolverse.sabsorted.messaging.receive.ReserveFile
import com.itoolverse.sabsorted.messaging.receive.SmsPart
import com.itoolverse.sabsorted.messaging.receive.StoredHeldFiles
import com.itoolverse.sabsorted.messaging.receive.StoredSeenMarks
import com.itoolverse.sabsorted.parser.MessageSorter
import java.io.File
import java.util.concurrent.Executor
import com.itoolverse.sabsorted.messaging.receive.ReceiveParts as Parts

private const val RESERVE_BYTES = 4 * 1024
private val SORTER = MessageSorter()

/** A part is written as "sender|time sent|text". */
internal val READER =
    PduReader { pdu, _ ->
        val (sender, sentAt, text) = String(pdu).split('|', limit = 3)
        SmsPart(sender, text, sentAt.toLong())
    }

internal fun incoming(
    sender: String,
    sentAt: Long,
    parts: List<String>,
    subId: Int = 1,
) = IncomingSms(parts.map { "$sender|$sentAt|$it".toByteArray() }, "3gpp", subId)

internal class ReceiveSide(
    private val phone: Phone,
    onCodes: (AlertKey.Row) -> Unit,
) : Parts {
    val inHand = InHand()
    val reduced =
        ReducedState(
            record = EndRecordFile(File(phone.folder, "ends")),
            clock = { phone.now },
            appVersion = 7,
            bootCount = { phone.boot },
            elapsed = phone.clock::now,
        )
    val store: ReceiveStore = phone.pointed<ReceiveStore>(AndroidReceiveStore(phone.access, phone.tables.tables))
    val pictures: PictureStore =
        phone.pointed<PictureStore>(
            AndroidPictureStore(
                phone.access,
                phone.tables.pictureTables,
                AndroidReceiveStore(phone.access, phone.tables.tables),
                { phone.now },
                PACKAGE,
            ),
        )
    val reserve = ReserveFile(File(phone.folder, "reserve"), RESERVE_BYTES)
    val held: HeldFiles =
        phone.pointed<HeldFiles>(StoredHeldFiles(File(phone.folder, "incoming_hold"), reserve, 7, files = phone.files))
    val floor: AlertFloor =
        phone.pointed<AlertFloor>(
            FileAlertFloor(File(phone.folder, "alert_floor"), files = phone.files, clock = { phone.now }),
        )
    val state: AlertStateFile = HeldAlertState(StoredAlertStateFile(File(phone.folder, "alert_state"), phone.files))
    val memory = AlertMemory()

    private val drained = ArrayDeque<Runnable>()
    private var isDraining = false

    // The poster's worker, run as soon as it is given work, on the thread that gave it.
    private val worker =
        Executor { work ->
            drained.add(work)
            if (!isDraining) {
                isDraining = true
                phone.clock.rested()
                try {
                    while (drained.isNotEmpty()) drained.removeFirst().run()
                } finally {
                    isDraining = false
                }
            }
        }
    val poster =
        CheckedPoster(
            port = phone.pointed<ShownAlerts>(phone.android),
            marks = StoredSeenMarks(store, held, pictures::setSeen),
            file = StoredSummaryFile(File(phone.folder, "alert_summary"), phone.files),
            groups = KeyedChatGroups(File(phone.folder, "chat_group_key"), phone.files, later = { it.run() }),
            clock = phone.clock,
            executor = worker,
            limit = phone.android.limit,
        )
    val copied = mutableListOf<String>()
    val copy =
        CopyCode(
            CodeClipboard { copied += it },
            { state.read().privacy() },
            { false },
            object : CopyNotices {
                override fun copied() = Unit

                override fun unlockFirst() = Unit

                override fun inApp() = Unit
            },
            sdk = 34,
        )
    private val newest = NewestAlerts(AutoCopyingAlerts(poster, copy, { it.run() }))
    val alerts: MessageAlerts = RecordedAlerts(newest, memory, onCodes)
    val settling =
        AlertSettling(
            dismissed = { tag, heard -> poster.dismissed(tag, heard) },
            forget = {},
            drop = {},
            forgetNewest = { newest.forget(it) },
        )

    override fun receiveStore() = store

    override fun heldFiles() = held

    override fun alertFloor() = floor

    override fun alertStateFile() = state

    override fun messageAlerts() = alerts

    override fun messageSorter() = SORTER

    override fun numberFormatter(): NumberFormatter = phone.facts
}
