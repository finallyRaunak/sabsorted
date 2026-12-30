package com.itoolverse.sabsorted.data.store

import android.content.Context
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.PartyRole

private const val MILLIS_IN_SECOND = 1_000L
private const val SMS_INBOX = "type=1"
private const val MMS_INBOX = "msg_box=1"
private const val UNSEEN = "seen=0 AND read=0"

private val SMS_FOUND_COLUMNS = arrayOf("_id", "address", "body", "sub_id")
private val SMS_UNSEEN_COLUMNS = arrayOf("_id", "date", "date_sent", "sub_id", "creator", "address", "body")
private val MMS_UNSEEN_COLUMNS = arrayOf("_id", "date", "date_sent", "sub_id", "creator")

/** [ReceiveStore] over Android's telephony provider. */
@Suppress("TooManyFunctions") // One for each thing asked of the store.
class AndroidReceiveStore internal constructor(
    private val access: SmsAccess,
    private val tables: ReceiveTables,
) : ReceiveStore {
    constructor(context: Context, access: SmsAccess) : this(access, AndroidReceiveTables(context))

    override fun setSeen(
        ref: MessageRef,
        dateMs: Long,
        seen: Boolean,
    ): Boolean =
        orElse(false) {
            val selection =
                when (ref.kind) {
                    MessageKind.SMS -> {
                        "_id=${ref.id} AND date=$dateMs"
                    }

                    // The table of picture messages counts in seconds.
                    MessageKind.MMS -> {
                        mmsWhere("_id=${ref.id} AND date=${dateMs / MILLIS_IN_SECOND}")
                    }
                }
            access.isReady() && tables.setSeen(ref.kind, seen, selection) > 0
        }

    override fun insert(sms: NewSms): Long = orElse(0L) { tables.insert(sms).coerceAtLeast(0) }

    override fun findSms(
        sms: NewSms,
        sinceMs: Long,
    ): StoreAnswer<List<Long>> = answer { matching(sms, "date>=$sinceMs", sameSim = true) }

    override fun isRepeat(
        ref: MessageRef,
        sms: NewSms,
    ): Boolean =
        orElse(false) {
            if ((sms.sentAtMs ?: 0) <= 0) return@orElse false
            // Only an SMS has these fields, so a picture message's id rules out no row.
            val others = if (ref.kind == MessageKind.SMS) "_id!=${ref.id} AND seen=1" else "seen=1"
            val found = answer { matching(sms, others, sameSim = false) }
            found is StoreAnswer.Rows && found.value.isNotEmpty()
        }

    /**
     * The ids of the inbox rows of [condition] that are [sms]. Sender and text are compared here, character for
     * character, so that they never stand in a query.
     */
    private fun matching(
        sms: NewSms,
        condition: String,
        sameSim: Boolean,
    ): List<Long> {
        val sent = sms.sentAtMs?.takeIf { it > 0 }
        val sentIs = if (sent == null) "(date_sent IS NULL OR date_sent=0)" else "date_sent=$sent"
        val selection = "$SMS_INBOX AND $sentIs AND $condition"
        return rows(MessageKind.SMS, SMS_FOUND_COLUMNS, selection) { row ->
            val isSame =
                row.text("address").orEmpty() == sms.sender.orEmpty() &&
                    row.text("body") == sms.body &&
                    (!sameSim || row.subId == sms.subId)
            row.id.takeIf { isSame }
        }.filterNotNull()
    }

    override fun unseen(sinceMs: Long): StoreAnswer<List<UnseenRow>> =
        answer {
            // Down to the second, as the table of picture messages keeps its times.
            val second = Math.floorDiv(sinceMs, MILLIS_IN_SECOND)
            val sms =
                rows(
                    MessageKind.SMS,
                    SMS_UNSEEN_COLUMNS,
                    "$SMS_INBOX AND $UNSEEN AND (date>=$sinceMs OR date_sent>=$sinceMs)",
                ) { unseenRow(MessageKind.SMS, it, 1, it.text("address"), it.text("body")) }
            val mms =
                rows(
                    MessageKind.MMS,
                    MMS_UNSEEN_COLUMNS,
                    mmsWhere("$MMS_INBOX AND $UNSEEN AND (date>=$second OR date_sent>=$second)"),
                ) { it.copied(MMS_UNSEEN_COLUMNS) }
            // The addresses are asked for once the messages are read, one query for each.
            sms + mms.map { unseenRow(MessageKind.MMS, it, MILLIS_IN_SECOND, senderOf(it.id), null) }
        }

    @Suppress("LongParameterList") // What differs between the two kinds.
    private fun unseenRow(
        kind: MessageKind,
        row: Row,
        unitMs: Long,
        sender: String?,
        body: String?,
    ) = UnseenRow(
        MessageRef(kind, row.id),
        sender,
        body,
        (row.number("date") ?: 0) * unitMs,
        row.number("date_sent")?.takeIf { it > 0 }?.let { it * unitMs },
        row.subId,
        row.text("creator"),
    )

    // A message is given without its sender rather than not at all.
    private fun senderOf(mmsId: Long): String? =
        orElse(null) {
            val addresses =
                tables.addresses(mmsId).rows(ADDRESS_COLUMNS, null, "_id", Int.MAX_VALUE) {
                    it.copied(ADDRESS_COLUMNS)
                }
            mmsParties(addresses).firstOrNull { it.role == PartyRole.FROM }?.address
        }

    override fun creatorOf(ref: MessageRef): String? =
        orElse(null) {
            if (!access.isReady()) return@orElse null
            val named = "_id=${ref.id}"
            val selection = if (ref.kind == MessageKind.SMS) named else mmsWhere(named)
            rows(ref.kind, arrayOf("_id", "creator"), selection) { it.text("creator") }.firstOrNull()
        }

    private fun <T> rows(
        kind: MessageKind,
        columns: Array<String>,
        selection: String,
        read: (Row) -> T,
    ): List<T> = tables.messages(kind).rows(columns, selection, null, Int.MAX_VALUE, read)

    /** Access is asked for before and after: without it the store answers with less and raises no error. */
    private fun <T> answer(query: () -> T): StoreAnswer<T> =
        orElse(StoreAnswer.Failed) {
            if (!access.isReady()) return@orElse StoreAnswer.NoAccess
            val answer = orElse(StoreAnswer.Failed) { StoreAnswer.Rows(query()) }
            if (access.isReady()) answer else StoreAnswer.NoAccess
        }

    // Nothing may get out of here: what calls is receiving a message, and an error's text could quote it.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private inline fun <T> orElse(
        otherwise: T,
        work: () -> T,
    ): T =
        try {
            work()
        } catch (e: Throwable) {
            otherwise
        }
}
