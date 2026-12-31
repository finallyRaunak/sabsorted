package com.itoolverse.sabsorted.data.store

import android.content.Context
import com.itoolverse.sabsorted.data.identity.OWN_ADDRESS_TOKEN
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef

private const val MILLIS_IN_SECOND = 1_000L
private const val NOTIFICATION = 130
private const val RETRIEVED = 132
private const val INBOX = 1
private const val VERSION_1_2 = 18
private const val FROM = 137
private const val UTF_8_NUMBER = 106
private const val NOTICES = "m_type=$NOTIFICATION AND msg_box=$INBOX"

private val NOTICE_COLUMNS = arrayOf("_id", "tr_id", "ct_l", "sub_id")
private val ARRIVED_COLUMNS = NOTICE_COLUMNS + arrayOf("m_type", "retr_txt")
private val THREAD_COLUMNS = arrayOf("_id", "thread_id", "creator")

/** [PictureStore] over Android's telephony provider. */
@Suppress("TooManyFunctions") // One for each thing asked of the store.
class AndroidPictureStore internal constructor(
    private val access: SmsAccess,
    private val tables: PictureTables,
    private val messages: ReceiveStore,
    private val now: () -> Long,
    private val ownPackage: String,
) : PictureStore {
    constructor(context: Context, access: SmsAccess) : this(
        access,
        AndroidPictureTables(context),
        AndroidReceiveStore(context, access),
        System::currentTimeMillis,
        context.packageName,
    )

    override fun insertNotice(
        notice: Notice,
        arrivedAtMs: Long,
    ): Long =
        orElse(0L) {
            val sender = notice.sender
            // The provider has no address column, so the thread is worked out from the sender first.
            val thread = sender?.let { orElse(null) { tables.threadOf(it) } }
            val id = tables.insertNotice(columnsOf(notice, arrivedAtMs, thread)).coerceAtLeast(0)
            if (id > 0 && sender != null) writeSender(id, sender)
            id
        }

    private fun columnsOf(
        notice: Notice,
        arrivedAtMs: Long,
        thread: Long?,
    ): Map<String, Any> =
        buildMap {
            put("m_type", NOTIFICATION)
            put("msg_box", INBOX)
            put("v", VERSION_1_2)
            put("date", arrivedAtMs / MILLIS_IN_SECOND)
            put("read", 0)
            put("seen", 0)
            put("tr_id", notice.transactionId)
            put("ct_l", notice.contentLocation)
            notice.expiresAtSeconds?.let { put("exp", it) }
            notice.size?.let { put("m_size", it) }
            notice.subject?.takeIf { it.isNotEmpty() }?.let {
                // Android keeps a subject as its bytes read one to a character, beside their character set.
                put("sub", String(it.toByteArray(), Charsets.ISO_8859_1))
                put("sub_cs", UTF_8_NUMBER)
            }
            notice.subId?.let { put("sub_id", it) }
            thread?.takeIf { it > 0 }?.let { put("thread_id", it) }
        }

    private fun writeSender(
        id: Long,
        sender: String,
    ): Boolean =
        orElse(false) {
            val values = mapOf<String, Any>("address" to sender, "type" to FROM, "charset" to UTF_8_NUMBER)
            tables.insertAddress(id, values) > 0
        }

    override fun findNotice(
        notice: Notice,
        arrivedAtMs: Long?,
    ): StoreAnswer<List<Long>> =
        answer {
            // The look before an alert leaves expired rows to the store, so that it reads only what still waits.
            val condition =
                if (arrivedAtMs == null) {
                    "(exp IS NULL OR exp<=0 OR exp>=${now() / MILLIS_IN_SECOND})"
                } else {
                    "date=${arrivedAtMs / MILLIS_IN_SECOND}"
                }
            tables
                .messages()
                .rows(NOTICE_COLUMNS, "$NOTICES AND $condition", "_id", Int.MAX_VALUE) { row ->
                    row.id.takeIf { notice.isOn(row, row.text("tr_id")) }
                }.filterNotNull()
        }

    override fun findArrived(
        notice: Notice,
        sinceMs: Long,
    ): StoreAnswer<List<Long>> =
        answer {
            val condition =
                "m_type IN ($NOTIFICATION, $RETRIEVED) AND msg_box=$INBOX AND date>=${sinceMs / MILLIS_IN_SECOND}"
            tables
                .messages()
                .rows(ARRIVED_COLUMNS, condition, "_id", Int.MAX_VALUE) { row ->
                    // A fetched message has an id of our own where a notice has its transaction id.
                    val isNotice = row.number("m_type") == NOTIFICATION.toLong()
                    // Kept there as a subject is, its bytes read one to a character.
                    val id =
                        if (isNotice) {
                            row.text("tr_id")
                        } else {
                            row.text("retr_txt")?.let { String(it.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8) }
                        }
                    row.id.takeIf { notice.isOn(row, id) }
                }.filterNotNull()
        }

    private fun Notice.isOn(
        row: Row,
        rowTransactionId: String?,
    ) = rowTransactionId == transactionId &&
        row.text("ct_l") == contentLocation &&
        (subId == null || row.subId == null || row.subId == subId)

    override fun setSeen(
        ref: MessageRef,
        dateMs: Long,
        seen: Boolean,
    ): Boolean = ref.kind == MessageKind.MMS && messages.setSeen(ref, dateMs, seen)

    override fun isSeen(id: Long): Boolean =
        orElse(false) {
            access.isReady() &&
                tables.messages().rows(arrayOf("_id", "seen"), "_id=$id", null, 1) { it.number("seen") } == listOf(1L)
        }

    override fun addSender(
        id: Long,
        sender: String,
    ): Boolean = orElse(false) { access.isReady() && (hasSender(id) || writeSender(id, sender)) }

    private fun hasSender(id: Long): Boolean =
        tables
            .addresses(id)
            .rows(arrayOf("_id", "type"), null, "_id", Int.MAX_VALUE) { it.number("type") }
            .any { it == FROM.toLong() }

    override fun finishSenders(): Int =
        orElse(0) {
            if (!access.isReady()) return@orElse 0
            tables
                .messages()
                .rows(THREAD_COLUMNS, NOTICES, "_id", Int.MAX_VALUE) { row ->
                    // Another app's row is never written to.
                    val creator = row.text("creator")
                    val isOurs = creator.isNullOrEmpty() || creator == ownPackage
                    if (isOurs) row.id to row.number("thread_id") else null
                }.filterNotNull()
                .count { (id, thread) -> orElse(false) { finish(id, thread) } }
        }

    private fun finish(
        id: Long,
        thread: Long?,
    ): Boolean {
        if (thread == null || thread <= 0 || hasSender(id)) return false
        val address = tables.addressOfThread(thread)?.takeUnless { it.equals(OWN_ADDRESS_TOKEN, ignoreCase = true) }
        return !address.isNullOrEmpty() && writeSender(id, address)
    }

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
