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
    /** False when a row may hold less than the file: the file then goes only once that row has been seen. */
    val isAllInRow: Boolean get() = true

    /** Its rows in the store; null when the store gives no answer. */
    fun find(): List<FoundRow>?

    /** As [find], for a file known to have a row, which may say less than the file does by now. */
    fun findStored(): List<FoundRow>? = find()

    /** Null when it is not known to be written. */
    fun insert(): FoundRow?

    fun ref(row: FoundRow): MessageRef

    fun setSeen(row: FoundRow): Boolean

    /** What of it the row does not hold is kept beside the row. False when that failed. */
    fun keepRest(row: FoundRow): Boolean = true

    fun saved(row: FoundRow): SavedMessage
}

/** The parts of a held message as they came, and the sent times of those that can be read. */
internal class RawParts(
    /** Marked as a copy: it is what is kept beside a row. */
    val copy: HeldMessage.RawSms,
    val sentTimes: List<Long>,
    val isPartMissing: Boolean,
)

/**
 * The inbox rows with the sender, SIM, exact arrival time and one of the sent times of [sms], whatever their
 * text; null when the store gives no answer. A row took its sent time from the first part that could be read
 * then, which need not be the first that can be read now.
 */
internal fun ReceiveStore.rowsOfAnyText(
    sms: NewSms,
    sentTimes: List<Long>,
): List<FoundRow>? {
    val times: List<Long?> = (listOfNotNull(sms.sentAtMs) + sentTimes).distinct().ifEmpty { listOf(null) }
    val answers =
        times.map {
            val asSent = NewSms(sms.sender, sms.body, sms.arrivedAtMs, it, sms.subId)
            rowsOf(receiving { findSmsAnyText(asSent, sms.arrivedAtMs) })
        }
    val found = answers.filterNotNull().flatten().filter { it.dateMs == sms.arrivedAtMs }
    return found.takeIf { it.isNotEmpty() || null !in answers }
}

/** [raw]: given when the message was held as its raw parts. */
internal class SmsEntry(
    private val sms: NewSms,
    private val store: ReceiveStore,
    private val held: HeldFiles,
    private val raw: RawParts? = null,
) : HeldEntry {
    private var isOtherText = false

    override val isAllInRow get() = raw == null

    // Only the row with this very arrival time: no other was given it.
    override fun find(): List<FoundRow>? =
        rowsOf(receiving { store.findSms(sms, sms.arrivedAtMs) })?.filter { it.dateMs == sms.arrivedAtMs }

    override fun findStored(): List<FoundRow>? {
        val same = find()
        if (raw == null || !same.isNullOrEmpty()) return same
        // An update may read more of it than the row has.
        val other = store.rowsOfAnyText(sms, raw.sentTimes)
        isOtherText = !other.isNullOrEmpty()
        return other
    }

    override fun insert(): FoundRow? {
        val id = receiving { store.insert(sms) } ?: 0
        return if (id > 0) FoundRow(id, sms.arrivedAtMs, isSeen = false) else null
    }

    override fun ref(row: FoundRow) = MessageRef(MessageKind.SMS, row.id)

    override fun setSeen(row: FoundRow): Boolean = receiving { store.setSeen(ref(row), row.dateMs, true) } == true

    override fun keepRest(row: FoundRow): Boolean {
        val rest = raw?.takeIf { it.isPartMissing || isOtherText }?.copy ?: return true
        return receiving { held.keepBeside(ref(row), row.dateMs, rest) } == true
    }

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
    override fun find(): List<FoundRow>? = rowsOf(receiving { notices.find(notice) })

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

private fun rowsOf(answer: StoreAnswer<List<FoundRow>>?) = (answer as? StoreAnswer.Rows)?.value
