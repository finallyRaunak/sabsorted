package com.itoolverse.sabsorted.data.store

import android.content.Context

private const val NOTIFICATION = 130
private const val RETRIEVED = 132
private const val INBOX = 1
private const val DRAFTS = 3
private const val VERSION_1_2 = 18
private const val UTF_8_NUMBER = 106
private const val FROM = 137
private const val TO = 151
private const val CC = 130

private const val MULTIPART_MIXED = "application/vnd.wap.multipart.mixed"
private const val MULTIPART_RELATED = "application/vnd.wap.multipart.related"
private const val LAYOUT = "application/smil"
private const val NOTICES = "m_type=$NOTIFICATION AND msg_box=$INBOX"
private const val BUFFER_BYTES = 64 * 1024

private val NOTICE_COLUMNS = arrayOf("_id", "date", "tr_id", "ct_l", "sub_id", "exp", "seen")

/** [FetchedStore] over Android's telephony provider. What an error says is dropped, as it could quote a message. */
@Suppress("TooManyFunctions") // One for each thing asked of the store.
class AndroidFetchedStore internal constructor(
    private val access: SmsAccess,
    private val tables: FetchedTables,
) : FetchedStore {
    constructor(context: Context, access: SmsAccess) : this(access, AndroidFetchedTables(context))

    override fun notices(): StoreAnswer<List<WaitingNotice>> =
        answer {
            tables.messages(NOTICE_COLUMNS, NOTICES).map { row ->
                WaitingNotice(
                    id = row.id,
                    dateSeconds = row.number("date") ?: 0,
                    transactionId = row.text("tr_id").orEmpty(),
                    contentLocation = row.text("ct_l").orEmpty(),
                    sender = senderOf(row.id),
                    subId = row.subId,
                    expiresAtSeconds = row.number("exp")?.takeIf { it > 0 },
                    isSeen = row.number("seen") == 1L,
                )
            }
        }

    private fun senderOf(id: Long): String? =
        tables.addresses(id).firstOrNull { it.number("type") == FROM.toLong() }?.text("address")

    override fun written(writeId: String): StoreAnswer<List<WrittenRow>> =
        answer {
            tables
                .messages(arrayOf("_id", "msg_box"), "m_type=$RETRIEVED AND tr_id=?", listOf(writeId))
                .map { WrittenRow(it.id, it.number("msg_box") == INBOX.toLong()) }
        }

    override fun insertDraft(
        content: FetchedContent,
        writeId: String,
    ): Long =
        write(0L) {
            val thread = content.chat.takeIf { it.isNotEmpty() }?.let { orElse(null) { tables.threadOf(it) } }
            tables.insertMessage(rowOf(content, writeId, thread)).coerceAtLeast(0)
        }

    private fun rowOf(
        content: FetchedContent,
        writeId: String,
        thread: Long?,
    ): Map<String, Any> =
        buildMap {
            put("m_type", RETRIEVED)
            put("msg_box", DRAFTS)
            put("v", VERSION_1_2)
            put("tr_id", writeId)
            content.origin?.let {
                put("ct_l", it.contentLocation)
                // Not `resp_txt`: Android's own reader of a message throws on a row that has it.
                put("retr_txt", asStored(it.transactionId))
                put("retr_txt_cs", UTF_8_NUMBER)
            }
            put("ct_t", if (content.parts.any { it.contentType == LAYOUT }) MULTIPART_RELATED else MULTIPART_MIXED)
            put("date", content.dateSeconds)
            content.sentAtSeconds?.let { put("date_sent", it) }
            put("m_size", content.parts.sumOf { it.data.size.toLong() })
            put("seen", 1)
            content.subject?.takeIf { it.isNotEmpty() }?.let {
                put("sub", asStored(it))
                put("sub_cs", UTF_8_NUMBER)
            }
            content.subId?.let { put("sub_id", it) }
            thread?.takeIf { it > 0 }?.let { put("thread_id", it) }
        }

    override fun fill(
        id: Long,
        content: FetchedContent,
    ): Boolean =
        write(false) {
            addressesOf(content).all { (type, address) ->
                val values = mapOf<String, Any>("address" to address, "type" to type, "charset" to UTF_8_NUMBER)
                tables.insertAddress(id, values) > 0
            } && content.parts.withIndex().all { (index, part) -> addPart(id, index, part) }
        }

    private fun addPart(
        id: Long,
        index: Int,
        part: FetchedPart,
    ): Boolean {
        val values =
            buildMap<String, Any> {
                // As Android's own writer numbers the layout, ahead of all.
                put("seq", if (part.contentType == LAYOUT) -1 else index)
                put("ct", part.contentType)
                part.name?.let { put("name", it) }
                part.contentLocation?.let { put("cl", it) }
                part.contentId?.let { put("cid", it) }
                part.text?.let {
                    put("chset", UTF_8_NUMBER)
                    put("text", it)
                }
            }
        val partId = tables.insertPart(id, values)
        return partId > 0 && (part.text != null || tables.writePart(partId, part.data))
    }

    override fun isWhole(
        id: Long,
        content: FetchedContent,
    ): Boolean = wholeness(id, content) == true

    /** As [isWhole], but null when the store did not answer or a part could not be opened. */
    internal fun wholeness(
        id: Long,
        content: FetchedContent,
    ): Boolean? =
        write<Boolean?>(null) {
            val row = tables.messages(arrayOf("_id", "sub"), "_id=$id").singleOrNull()
            row != null &&
                row.text("sub").orEmpty() == content.subject?.let(::asStored).orEmpty() &&
                holdsAddresses(id, content) &&
                holdsParts(id, content)
        }

    private fun holdsAddresses(
        id: Long,
        content: FetchedContent,
    ): Boolean {
        val stored = tables.addresses(id).map { "${it.number("type")} ${it.text("address")}" }
        return stored.sorted() == addressesOf(content).map { (type, address) -> "$type $address" }.sorted()
    }

    private fun holdsParts(
        id: Long,
        content: FetchedContent,
    ): Boolean {
        val stored =
            tables.parts(id).map { row ->
                val length =
                    row
                        .text("text")
                        ?.toByteArray()
                        ?.size
                        ?.toLong() ?: lengthOf(row.id)
                "${row.text("ct")} $length"
            }
        val wanted = content.parts.map { "${it.contentType} ${it.text?.toByteArray()?.size ?: it.data.size}" }
        return stored.sorted() == wanted.sorted()
    }

    private fun lengthOf(partId: Long): Long =
        tables.openPart(partId)?.use { stream ->
            val buffer = ByteArray(BUFFER_BYTES)
            generateSequence { stream.read(buffer).takeIf { it >= 0 } }.sumOf { it.toLong() }
        } ?: error("a part cannot be opened")

    override fun moveToInbox(
        id: Long,
        writeId: String,
        seen: Boolean,
    ): Boolean =
        write(false) {
            // The provider marked the draft read.
            val values = mapOf<String, Any>("msg_box" to INBOX, "read" to 0, "seen" to if (seen) 1 else 0)
            tables.update(values, draft(id), listOf(writeId)) == 1
        }

    private fun draft(id: Long) = "_id=$id AND m_type=$RETRIEVED AND msg_box=$DRAFTS AND tr_id=?"

    override fun deleteDraft(
        id: Long,
        writeId: String,
    ): Boolean =
        write(false) {
            tables.delete(draft(id), listOf(writeId))
            tables.messages(arrayOf("_id"), draft(id), listOf(writeId)).isEmpty()
        }

    override fun deleteNotice(notice: WaitingNotice): Boolean =
        write(false) {
            val arguments = mutableListOf<String>()

            // "=" never matches an empty value.
            fun holds(
                column: String,
                value: String,
            ) = if (value.isEmpty()) {
                "($column IS NULL OR $column='')"
            } else {
                arguments += value
                "$column=?"
            }
            val selection =
                "_id=${notice.id} AND $NOTICES AND date=${notice.dateSeconds} AND " +
                    "${holds("tr_id", notice.transactionId)} AND ${holds("ct_l", notice.contentLocation)}"
            tables.delete(selection, arguments)
            // Still a notice with these at that id: it was not removed.
            tables.messages(arrayOf("_id"), selection, arguments).isEmpty()
        }

    private fun addressesOf(content: FetchedContent): List<Pair<Int, String>> =
        listOfNotNull(content.sender?.let { FROM to it }) +
            content.to.map { TO to it } +
            content.cc.map { CC to it }

    // Android keeps a subject as its bytes read one to a character, beside their character set.
    private fun asStored(text: String) = String(text.toByteArray(), Charsets.ISO_8859_1)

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
