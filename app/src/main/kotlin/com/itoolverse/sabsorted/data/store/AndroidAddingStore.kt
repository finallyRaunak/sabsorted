package com.itoolverse.sabsorted.data.store

import android.content.ContentValues
import android.content.Context
import android.provider.Telephony
import androidx.core.net.toUri
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.PartyRole
import java.io.OutputStream

private const val SEND_REQUEST = 128
private const val RETRIEVED = 132
private const val INBOX = 1
private const val SENT = 2
private const val DRAFTS = 3
private const val FAILED = 5
private const val VERSION_1_2 = 18
private const val UTF_8_NUMBER = 106
private const val NO_SIM = -1
private const val MILLIS_IN_SECOND = 1_000L

private const val MULTIPART_MIXED = "application/vnd.wap.multipart.mixed"
private const val MULTIPART_RELATED = "application/vnd.wap.multipart.related"

/** Each call may throw. As [FetchedTables], and what else adding asks for. */
@Suppress("TooManyFunctions") // One for each thing asked of the provider.
internal interface AddingTables {
    /** The new id, or 0 when the store refused the row. */
    fun insertSms(values: Map<String, Any>): Long

    fun insertMessage(values: Map<String, Any>): Long

    fun insertAddress(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long

    fun insertPart(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long

    fun openOutput(partId: Long): OutputStream?

    /** Rows of the table of picture messages. */
    fun messages(
        columns: Array<String>,
        selection: String,
        arguments: List<String>,
    ): List<Row>

    fun update(
        values: Map<String, Any>,
        selection: String,
        arguments: List<String>,
    ): Int

    fun delete(
        selection: String,
        arguments: List<String>,
    ): Int

    fun threadOf(addresses: Set<String>): Long?
}

/** [AddingStore] over Android's telephony provider. What an error says is dropped, as it could quote a message. */
@Suppress("TooManyFunctions") // One for each thing asked of the store.
class AndroidAddingStore internal constructor(
    private val access: SmsAccess,
    private val tables: AddingTables,
) : AddingStore {
    constructor(context: Context, access: SmsAccess) : this(access, AndroidAddingTables(context))

    override fun insertSms(sms: AddedSms): Long =
        work(0L) {
            val values =
                buildMap<String, Any> {
                    sms.address?.let { put("address", it) }
                    put("body", sms.body)
                    put("date", sms.dateMs)
                    sms.dateSentMs?.let { put("date_sent", it) }
                    put("type", boxNumber(sms.box))
                    put("read", if (sms.isRead) 1 else 0)
                    put("seen", 1)
                    // Said, or Android may put the default SIM in.
                    put("sub_id", NO_SIM)
                }
            tables.insertSms(values).coerceAtLeast(0)
        }

    override fun insertDraft(picture: AddedPicture): Long =
        work(0L) {
            val thread = picture.chat.takeIf { it.isNotEmpty() }?.let { quietly(null) { tables.threadOf(it) } }
            val id = tables.insertMessage(rowOf(picture, thread)).coerceAtLeast(0)
            val isAddressed =
                id > 0 &&
                    picture.parties.all { party ->
                        val values =
                            mapOf<String, Any>(
                                "address" to party.address,
                                "type" to typeOf(party.role),
                                "charset" to UTF_8_NUMBER,
                            )
                        tables.insertAddress(id, values) > 0
                    }
            if (isAddressed) id else 0
        }

    private fun rowOf(
        picture: AddedPicture,
        thread: Long?,
    ): Map<String, Any> =
        buildMap {
            put("m_type", if (picture.box == MessageBox.INBOX) RETRIEVED else SEND_REQUEST)
            put("msg_box", DRAFTS)
            put("v", VERSION_1_2)
            put("tr_id", picture.trId)
            put("ct_t", if (picture.hasLayout) MULTIPART_RELATED else MULTIPART_MIXED)
            put("date", Math.floorDiv(picture.dateMs, MILLIS_IN_SECOND))
            picture.dateSentMs?.let { put("date_sent", Math.floorDiv(it, MILLIS_IN_SECOND)) }
            put("m_size", picture.size)
            put("read", if (picture.isRead) 1 else 0)
            put("seen", 1)
            picture.subject?.takeIf { it.isNotEmpty() }?.let {
                // Android keeps a subject as its bytes read one to a character.
                put("sub", String(it.toByteArray(), Charsets.ISO_8859_1))
                put("sub_cs", UTF_8_NUMBER)
            }
            put("sub_id", NO_SIM)
            thread?.takeIf { it > 0 }?.let { put("thread_id", it) }
        }

    override fun addPart(
        messageId: Long,
        part: AddedPart,
    ): Long =
        work(0L) {
            val values =
                buildMap<String, Any> {
                    put("seq", part.index)
                    put("ct", part.contentType)
                    part.name?.let {
                        put("name", it)
                        put("cl", it)
                    }
                    part.text?.let {
                        put("chset", UTF_8_NUMBER)
                        put("text", it)
                    }
                }
            tables.insertPart(messageId, values).coerceAtLeast(0)
        }

    override fun openPart(partId: Long): OutputStream? = work(null) { tables.openOutput(partId) }

    override fun trIdOf(id: Long): String? =
        work(null) {
            tables.messages(arrayOf("_id", "tr_id"), "_id=$id", emptyList()).singleOrNull()?.text("tr_id")
        }

    override fun rowsWith(trId: String): StoreAnswer<List<AddedRow>> =
        quietly(StoreAnswer.Failed) {
            if (!access.isReady()) return@quietly StoreAnswer.NoAccess
            val rows =
                tables
                    .messages(arrayOf("_id", "msg_box"), "tr_id=?", listOf(trId))
                    .map { AddedRow(it.id, it.number("msg_box") == DRAFTS.toLong()) }
            if (access.isReady()) StoreAnswer.Rows(rows) else StoreAnswer.NoAccess
        }

    override fun moveToBox(
        id: Long,
        trId: String,
        box: MessageBox,
        isRead: Boolean,
    ): Boolean =
        work(false) {
            val values = mapOf<String, Any>("msg_box" to boxNumber(box), "read" to if (isRead) 1 else 0, "seen" to 1)
            tables.update(values, draft(id), listOf(trId)) == 1
        }

    override fun deleteDraft(
        id: Long,
        trId: String,
    ): Boolean =
        work(false) {
            tables.delete(draft(id), listOf(trId))
            tables.messages(arrayOf("_id"), draft(id), listOf(trId)).isEmpty()
        }

    private fun draft(id: Long) = "_id=$id AND msg_box=$DRAFTS AND tr_id=?"

    // Nothing else than these is ever added, so that no app sends it.
    private fun boxNumber(box: MessageBox) =
        when (box) {
            MessageBox.INBOX -> INBOX
            MessageBox.SENT -> SENT
            else -> FAILED
        }

    @Suppress("MagicNumber") // The address types of a picture message.
    private fun typeOf(role: PartyRole) =
        when (role) {
            PartyRole.FROM -> 137
            PartyRole.TO -> 151
            PartyRole.CC -> 130
            PartyRole.BCC -> 129
        }

    private fun <T> work(
        otherwise: T,
        work: () -> T,
    ): T = quietly(otherwise) { if (access.isReady()) work() else otherwise }

    // An Error is let through, so that the app's own handler ends the process.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private inline fun <T> quietly(
        otherwise: T,
        work: () -> T,
    ): T =
        try {
            work()
        } catch (e: Exception) {
            otherwise
        }
}

internal class AndroidAddingTables(
    context: Context,
) : AddingTables {
    private val resolver = context.applicationContext.contentResolver
    private val pictures = AndroidFetchedTables(context)

    override fun insertSms(values: Map<String, Any>): Long {
        val row = ContentValues()
        values.forEach { (column, value) ->
            when (value) {
                is Int -> row.put(column, value)
                is Long -> row.put(column, value)
                else -> row.put(column, value.toString())
            }
        }
        return resolver.insert(Telephony.Sms.CONTENT_URI, row)?.lastPathSegment?.toLongOrNull() ?: 0
    }

    override fun insertMessage(values: Map<String, Any>) = pictures.insertMessage(values)

    override fun insertAddress(
        mmsId: Long,
        values: Map<String, Any>,
    ) = pictures.insertAddress(mmsId, values)

    override fun insertPart(
        mmsId: Long,
        values: Map<String, Any>,
    ) = pictures.insertPart(mmsId, values)

    override fun openOutput(partId: Long): OutputStream? =
        resolver.openOutputStream("content://mms/part/$partId".toUri())

    override fun messages(
        columns: Array<String>,
        selection: String,
        arguments: List<String>,
    ) = pictures.messages(columns, selection, arguments)

    override fun update(
        values: Map<String, Any>,
        selection: String,
        arguments: List<String>,
    ) = pictures.update(values, selection, arguments)

    override fun delete(
        selection: String,
        arguments: List<String>,
    ) = pictures.delete(selection, arguments)

    override fun threadOf(addresses: Set<String>) = pictures.threadOf(addresses)
}
