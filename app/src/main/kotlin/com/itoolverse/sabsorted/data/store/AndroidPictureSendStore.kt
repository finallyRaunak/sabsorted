package com.itoolverse.sabsorted.data.store

import android.content.Context
import com.itoolverse.sabsorted.data.model.MessageBox

private const val SEND_REQUEST = 128
private const val SENT = 2
private const val DRAFTS = 3
private const val OUTBOX = 4
private const val FAILED = 5
private const val VERSION_1_2 = 18
private const val MIXED = "application/vnd.wap.multipart.mixed"

/** [PictureSendStore] over Android's telephony provider. What an error says is dropped. */
@Suppress("TooManyFunctions") // The store's acts and what each is made of.
class AndroidPictureSendStore internal constructor(
    private val access: SmsAccess,
    private val tables: FetchedTables,
) : PictureSendStore {
    constructor(context: Context, access: SmsAccess) : this(access, AndroidFetchedTables(context))

    // Addresses and parts are written and compared as those of a fetched message are.
    private val whole = AndroidFetchedStore(access, tables)

    override fun rows(transactionId: String): StoreAnswer<List<PictureRow>> =
        answer {
            tables
                .messages(arrayOf("_id", "msg_box"), "m_type=$SEND_REQUEST AND tr_id=?", listOf(transactionId))
                .map { PictureRow(it.id, boxOf(it.number("msg_box"))) }
        }

    override fun insertDraft(message: OutgoingPicture): Long =
        write(0L) {
            val thread = orElse(null) { tables.threadOf(message.recipients.toSet()) }
            tables.insertMessage(rowOf(message, thread)).coerceAtLeast(0)
        }

    private fun rowOf(
        message: OutgoingPicture,
        thread: Long?,
    ): Map<String, Any> =
        buildMap {
            put("m_type", SEND_REQUEST)
            put("msg_box", DRAFTS)
            put("v", VERSION_1_2)
            put("tr_id", message.transactionId)
            put("ct_t", MIXED)
            put("date", message.dateSeconds)
            put("m_size", message.parts.sumOf { it.data.size.toLong() })
            put("read", 1)
            put("seen", 1)
            message.subId?.let { put("sub_id", it) }
            thread?.takeIf { it > 0 }?.let { put("thread_id", it) }
        }

    override fun fill(
        id: Long,
        message: OutgoingPicture,
    ): Boolean = whole.fill(id, message.content())

    override fun isWhole(
        id: Long,
        message: OutgoingPicture,
    ): Boolean? = whole.wholeness(id, message.content())

    override fun setBox(
        id: Long,
        transactionId: String,
        box: MessageBox,
        subId: Int?,
    ): Boolean {
        val number = numberOf(box) ?: return false
        return write(false) {
            val values = mapOf<String, Any>("msg_box" to number) + subId?.let { mapOf("sub_id" to it) }.orEmpty()
            tables.update(values, own(id), listOf(transactionId)) == 1
        }
    }

    override fun delete(
        id: Long,
        transactionId: String,
    ): Boolean =
        write(false) {
            tables.delete(own(id), listOf(transactionId))
            tables.messages(arrayOf("_id"), own(id), listOf(transactionId)).isEmpty()
        }

    override fun outboxRows(): StoreAnswer<List<PictureOutboxRow>> =
        answer {
            tables
                .messages(arrayOf("_id", "tr_id"), "m_type=$SEND_REQUEST AND msg_box=$OUTBOX")
                .map { PictureOutboxRow(it.id, it.text("tr_id").orEmpty()) }
        }

    private fun own(id: Long) = "_id=$id AND m_type=$SEND_REQUEST AND tr_id=?"

    private fun boxOf(number: Long?) =
        when (number?.toInt()) {
            SENT -> MessageBox.SENT
            DRAFTS -> MessageBox.DRAFT
            OUTBOX -> MessageBox.OUTBOX
            FAILED -> MessageBox.FAILED
            else -> MessageBox.UNKNOWN
        }

    private fun numberOf(box: MessageBox): Int? =
        when (box) {
            MessageBox.SENT -> SENT
            MessageBox.OUTBOX -> OUTBOX
            MessageBox.FAILED -> FAILED
            else -> null
        }

    /** Access is asked for before and after: without it the store answers with less and raises no error. */
    private fun <T> answer(query: () -> T): StoreAnswer<T> =
        orElse(StoreAnswer.Failed) {
            if (!access.isReady()) return@orElse StoreAnswer.NoAccess
            val answer = orElse(StoreAnswer.Failed) { StoreAnswer.Rows(query()) }
            if (access.isReady()) answer else StoreAnswer.NoAccess
        }

    private fun <T> write(
        otherwise: T,
        work: () -> T,
    ): T = orElse(otherwise) { if (access.isReady()) work() else otherwise }

    // An Error is let through, so that the app's own handler ends the process.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private inline fun <T> orElse(
        otherwise: T,
        work: () -> T,
    ): T =
        try {
            work()
        } catch (e: Exception) {
            otherwise
        }
}
