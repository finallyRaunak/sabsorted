package com.itoolverse.sabsorted.data.store

private const val MILLIS_IN_SECOND = 1_000L

/** A notice that waits in the inbox. */
@Suppress("LongParameterList") // What the row of a notice says.
class WaitingNotice(
    val id: Long,
    val dateSeconds: Long,
    val transactionId: String,
    val contentLocation: String,
    val sender: String?,
    val subId: Int?,
    val expiresAtSeconds: Long?,
    val isSeen: Boolean,
) {
    val dateMs get() = dateSeconds * MILLIS_IN_SECOND

    override fun toString() = "WaitingNotice($id)"
}

/** A part of a fetched message. [text] is set where the store keeps it as text, else [data] goes to a file. */
@Suppress("LongParameterList") // What is written of a part.
class FetchedPart(
    val contentType: String,
    val data: ByteArray,
    val text: String?,
    val name: String? = null,
    val contentId: String? = null,
    val contentLocation: String? = null,
) {
    override fun toString() = "FetchedPart(${data.size} bytes)"
}

/**
 * What the notice of a fetched message said of it. It is written on the message's row, as `ct_l` and
 * `resp_txt`, and is then all that shows that this notice has arrived before, once its own row is gone.
 */
class NoticeOrigin(
    val transactionId: String,
    val contentLocation: String,
) {
    override fun toString() = "NoticeOrigin(content hidden)"
}

/** What is written of a fetched message. [chat] is who its thread is with, this phone left out. */
@Suppress("LongParameterList") // What a message says.
class FetchedContent(
    val sender: String?,
    val to: List<String>,
    val cc: List<String>,
    val subject: String?,
    val dateSeconds: Long,
    val sentAtSeconds: Long?,
    val subId: Int?,
    val parts: List<FetchedPart>,
    val chat: Set<String>,
    val origin: NoticeOrigin? = null,
) {
    override fun toString() = "FetchedContent(${parts.size} parts)"
}

/** A message that carries a `write_id` of ours. */
data class WrittenRow(
    val id: Long,
    val isInbox: Boolean,
)

/**
 * Android's store as the writing of a fetched picture message uses it. Every call checks the SMS role and the
 * permission first, blocks its thread and throws nothing. A message is written as a draft, which nothing shows,
 * and moves to the inbox in one update once all of it is there.
 */
@Suppress("TooManyFunctions") // One for each step of the write.
interface FetchedStore {
    /** Every notice in the inbox. */
    fun notices(): StoreAnswer<List<WaitingNotice>>

    /** Every message row with [writeId] as its transaction id. */
    fun written(writeId: String): StoreAnswer<List<WrittenRow>>

    /** The first row of the draft. Its id, or 0 when the store refused it. */
    fun insertDraft(
        content: FetchedContent,
        writeId: String,
    ): Long

    /** The addresses and parts of a draft. False when one of them was refused. */
    fun fill(
        id: Long,
        content: FetchedContent,
    ): Boolean

    /** Whether the row [id] has the subject, every address and every part of [content] at its full length. */
    fun isWhole(
        id: Long,
        content: FetchedContent,
    ): Boolean

    /** Moves the draft to the inbox, unread. True only when that one row changed. */
    fun moveToInbox(
        id: Long,
        writeId: String,
        seen: Boolean,
    ): Boolean

    /** True when no draft [id] of [writeId] is left. A message outside the drafts is never touched. */
    fun deleteDraft(
        id: Long,
        writeId: String,
    ): Boolean

    /** Deletes the notice only while it is still this one. True when it is no longer at that id. */
    fun deleteNotice(notice: WaitingNotice): Boolean
}
