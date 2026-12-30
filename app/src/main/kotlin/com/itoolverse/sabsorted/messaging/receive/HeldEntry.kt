// A held message as something that can be put in Android's store: an SMS or the notice of a picture message.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.FoundRow
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.alert.AlertContent

private const val MILLIS_IN_SECOND = 1_000L

/** Nothing here may throw past [receiving]. */
internal interface HeldEntry {
    /** Its rows in the store; none also when the store cannot say. */
    fun find(): List<FoundRow>

    /** Null when it is not known to be written. */
    fun insert(): FoundRow?

    fun ref(row: FoundRow): MessageRef

    fun setSeen(row: FoundRow): Boolean

    /** What of it the row does not hold is kept beside the row. False when that failed. */
    fun keepRest(row: FoundRow): Boolean = true

    fun saved(row: FoundRow): SavedMessage
}

/** [rest]: the raw parts, when a part of the message cannot be read. */
internal class SmsEntry(
    private val sms: NewSms,
    private val store: ReceiveStore,
    private val held: HeldFiles,
    private val rest: HeldMessage.RawSms? = null,
) : HeldEntry {
    // Only the row with this very arrival time: no other was given it.
    override fun find(): List<FoundRow> =
        rowsOf(receiving { store.findSms(sms, sms.arrivedAtMs) }).filter { it.dateMs == sms.arrivedAtMs }

    override fun insert(): FoundRow? {
        val id = receiving { store.insert(sms) } ?: 0
        return if (id > 0) FoundRow(id, sms.arrivedAtMs, isSeen = false) else null
    }

    override fun ref(row: FoundRow) = MessageRef(MessageKind.SMS, row.id)

    override fun setSeen(row: FoundRow): Boolean = receiving { store.setSeen(ref(row), row.dateMs, true) } == true

    override fun keepRest(row: FoundRow): Boolean =
        rest == null || receiving { held.keepBeside(ref(row), row.dateMs, rest) } == true

    override fun saved(row: FoundRow) =
        SavedMessage(
            Kept.Row(ref(row)),
            sms.sender,
            sms.body,
            sms.subId,
            row.dateMs,
            sms.sentAtMs,
            AlertContent.TEXT,
        )
}

internal class NoticeEntry(
    private val notice: HeldMessage.Notice,
    private val read: ReadNotice,
    private val notices: HeldNotices,
) : HeldEntry {
    override fun find(): List<FoundRow> = rowsOf(receiving { notices.find(notice) })

    override fun insert(): FoundRow? {
        val id = receiving { notices.insert(notice) } ?: 0
        // The store keeps these times in whole seconds.
        val dateMs = notice.arrivedAtMs / MILLIS_IN_SECOND * MILLIS_IN_SECOND
        return if (id > 0) FoundRow(id, dateMs, isSeen = false) else null
    }

    override fun ref(row: FoundRow) = MessageRef(MessageKind.MMS, row.id)

    override fun setSeen(row: FoundRow): Boolean = receiving { notices.setSeen(row.id, row.dateMs) } == true

    override fun saved(row: FoundRow) =
        SavedMessage(
            Kept.Row(ref(row)),
            read.sender,
            body = null,
            notice.subId,
            row.dateMs,
            sentAtMs = null,
            AlertContent.PICTURE_WAITING,
        )
}

private fun rowsOf(answer: StoreAnswer<List<FoundRow>>?) = (answer as? StoreAnswer.Rows)?.value.orEmpty()
