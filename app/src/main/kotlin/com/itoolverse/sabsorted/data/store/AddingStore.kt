// What a restore or an import writes to Android's store. Nothing here changes or deletes a row that it did not
// itself write as a draft.

package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.Party
import java.io.OutputStream

/** An old SMS. [box] is inbox, sent or failed. It is written as seen, with no SIM. */
@Suppress("LongParameterList") // What the row holds.
class AddedSms(
    val address: String?,
    val body: String,
    val dateMs: Long,
    val dateSentMs: Long?,
    val box: MessageBox,
    val isRead: Boolean,
) {
    override fun toString() = "AddedSms(content hidden)"
}

/** The row and addresses of an old picture message. [box] is where it goes once it is whole. */
@Suppress("LongParameterList") // What the row holds.
class AddedPicture(
    /** Ours, new for every draft: the only thing that finds a half written one again. */
    val trId: String,
    val parties: List<Party>,
    /** Who its thread is with, this phone left out. */
    val chat: Set<String>,
    val dateMs: Long,
    val dateSentMs: Long?,
    val box: MessageBox,
    val isRead: Boolean,
    val subject: String?,
    val hasLayout: Boolean,
    val size: Long,
) {
    override fun toString() = "AddedPicture(content hidden)"
}

/** A part kept as text has [text]; the bytes of another are written to [AddingStore.openPart]. */
class AddedPart(
    val index: Int,
    val contentType: String,
    val name: String?,
    val text: String?,
) {
    override fun toString() = "AddedPart($index)"
}

/** A message row that carries a transaction id of ours. */
data class AddedRow(
    val id: Long,
    val isDraft: Boolean,
)

/**
 * Every call checks the SMS role and the permission first, blocks its thread and throws nothing of the store's.
 * An insert returns 0 when the row was not written (DATA-3).
 */
interface AddingStore {
    fun insertSms(sms: AddedSms): Long

    /** The draft row and its addresses. 0 when either was refused; then no draft of its id is whole. */
    fun insertDraft(picture: AddedPicture): Long

    fun addPart(
        messageId: Long,
        part: AddedPart,
    ): Long

    /** Null when the bytes cannot be written. */
    fun openPart(partId: Long): OutputStream?

    /** The transaction id of picture message [id], null when it has none or cannot be read. */
    fun trIdOf(id: Long): String?

    /** Every message row with [trId] as its transaction id. */
    fun rowsWith(trId: String): StoreAnswer<List<AddedRow>>

    /** Moves the draft to [box], seen. True only when that one row changed. */
    fun moveToBox(
        id: Long,
        trId: String,
        box: MessageBox,
        isRead: Boolean,
    ): Boolean

    /** True when no draft [id] of [trId] is left. A message outside the drafts is never touched. */
    fun deleteDraft(
        id: Long,
        trId: String,
    ): Boolean
}
