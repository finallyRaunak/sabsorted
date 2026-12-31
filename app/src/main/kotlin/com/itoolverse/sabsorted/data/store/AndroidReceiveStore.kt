package com.itoolverse.sabsorted.data.store

import android.content.Context
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.PartyRole

private const val MILLIS_IN_SECOND = 1_000L
private const val SMS_INBOX = "type=1"
private const val MMS_INBOX = "msg_box=1"
private const val UNSEEN = "seen=0 AND read=0"

private val SMS_FOUND_COLUMNS = arrayOf("_id", "date", "seen", "address", "body", "sub_id")
private val SMS_UNSEEN_COLUMNS = arrayOf("_id", "date", "date_sent", "sub_id", "creator", "address", "body")

// `m_type` of a picture message that is not downloaded yet.
private const val NOTICE_TYPE = 130L
private val MMS_UNSEEN_COLUMNS = arrayOf("_id", "date", "date_sent", "sub_id", "creator", "m_type")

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
    ): Boolean = orElse(false) { access.isReady() && tables.setSeen(ref.kind, seen, named(ref, dateMs)) > 0 }

    override fun isSeen(
        ref: MessageRef,
        dateMs: Long,
    ): Boolean? =
        orElse(null) {
            if (!access.isReady()) return@orElse null
            val found = rows(ref.kind, arrayOf("_id", "seen"), named(ref, dateMs)) { it.number("seen") == 1L }
            found.firstOrNull()
        }

    private fun named(
        ref: MessageRef,
        dateMs: Long,
    ): String =
        when (ref.kind) {
            MessageKind.SMS -> {
                "_id=${ref.id} AND date=$dateMs"
            }

            // The table of picture messages counts in seconds.
            MessageKind.MMS -> {
                mmsWhere("_id=${ref.id} AND date=${dateMs / MILLIS_IN_SECOND}")
            }
        }

    override fun insert(sms: NewSms): Long = orElse(0L) { tables.insert(sms).coerceAtLeast(0) }

    override fun findSms(
        sms: NewSms,
        sinceMs: Long,
    ): StoreAnswer<List<FoundRow>> = answer { matching(sms, "date>=$sinceMs", sameSim = true) }

    override fun findSmsAnyText(
        sms: NewSms,
        sinceMs: Long,
    ): StoreAnswer<List<FoundRow>> = answer { matching(sms, "date>=$sinceMs", sameSim = true, anyText = true) }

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
        anyText: Boolean = false,
    ): List<FoundRow> {
        val sent = sms.sentAtMs?.takeIf { it > 0 }
        val sentIs = if (sent == null) "(date_sent IS NULL OR date_sent=0)" else "date_sent=$sent"
        val selection = "$SMS_INBOX AND $sentIs AND $condition"
        return rows(MessageKind.SMS, SMS_FOUND_COLUMNS, selection) { row ->
            val isSame =
                row.text("address").orEmpty() == sms.sender.orEmpty() &&
                    (anyText || row.text("body") == sms.body) &&
                    (!sameSim || sms.subId == null || row.subId == sms.subId)
            if (isSame) FoundRow(row.id, row.number("date") ?: 0, row.number("seen") == 1L) else null
        }.filterNotNull()
    }

    override fun unseen(
        kind: MessageKind,
        sinceMs: Long,
        aboveId: Long?,
    ): StoreAnswer<List<UnseenRow>> =
        answer {
            when (kind) {
                MessageKind.SMS -> unseenSms(sinceMs, aboveId)
                MessageKind.MMS -> unseenMms(sinceMs, aboveId)
            }
        }

    private fun unseenSms(
        sinceMs: Long,
        aboveId: Long?,
    ): List<UnseenRow> {
        val selection = "$SMS_INBOX AND $UNSEEN AND ${recent(sinceMs, aboveId)}"
        return rows(MessageKind.SMS, SMS_UNSEEN_COLUMNS, selection) {
            unseenRow(MessageKind.SMS, it, 1, it.text("address"), it.text("body"))
        }
    }

    private fun unseenMms(
        sinceMs: Long,
        aboveId: Long?,
    ): List<UnseenRow> {
        // Down to the second, as the table of picture messages keeps its times.
        val second = Math.floorDiv(sinceMs, MILLIS_IN_SECOND)
        val selection = mmsWhere("$MMS_INBOX AND $UNSEEN AND ${recent(second, aboveId)}")
        val found = rows(MessageKind.MMS, MMS_UNSEEN_COLUMNS, selection) { it.copied(MMS_UNSEEN_COLUMNS) }
        // The addresses are asked for once the messages are read, one query for each.
        return found.map { unseenRow(MessageKind.MMS, it, MILLIS_IN_SECOND, senderOf(it.id), null) }
    }

    /** [since] is in the unit of the table's times. */
    private fun recent(
        since: Long,
        aboveId: Long?,
    ): String {
        val above = if (aboveId == null) "" else " OR _id>$aboveId"
        return "(date>=$since OR date_sent>=$since$above)"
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
        kind == MessageKind.MMS && row.number("m_type") == NOTICE_TYPE,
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
