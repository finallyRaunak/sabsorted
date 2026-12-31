// The row of a picture message being sent: a send request, told apart by the transaction id the app gave it.

package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.identity.OWN_ADDRESS_TOKEN
import com.itoolverse.sabsorted.data.model.MessageBox

/** A picture message to send, as its row holds it. */
@Suppress("LongParameterList") // What is written of a message.
class OutgoingPicture(
    val transactionId: String,
    val recipients: List<String>,
    val parts: List<FetchedPart>,
    val dateSeconds: Long,
    val subId: Int?,
) {
    /** For the writing of addresses and parts. The network fills in who it is from, as Android's writer has it. */
    internal fun content() =
        FetchedContent(
            sender = OWN_ADDRESS_TOKEN,
            to = recipients,
            cc = emptyList(),
            subject = null,
            dateSeconds = dateSeconds,
            sentAtSeconds = null,
            subId = subId,
            parts = parts,
            chat = recipients.toSet(),
        )

    override fun toString() = "OutgoingPicture(content hidden)"
}

/** A send request in the store. */
data class PictureRow(
    val id: Long,
    val box: MessageBox,
)

/** A send request in the outbox. */
data class PictureOutboxRow(
    val id: Long,
    val transactionId: String,
)

/**
 * Android's store as the sending of a picture message uses it. Every call checks the SMS role and the permission,
 * blocks its thread and throws nothing. A row is written as a draft, which nothing shows, and takes its box once
 * all of it is there.
 */
interface PictureSendStore {
    /** Every send request with [transactionId]. */
    fun rows(transactionId: String): StoreAnswer<List<PictureRow>>

    /** The first row of the draft. Its id, or 0 when the store refused it. */
    fun insertDraft(message: OutgoingPicture): Long

    /** The addresses and parts of a draft. False when one of them was refused. */
    fun fill(
        id: Long,
        message: OutgoingPicture,
    ): Boolean

    /**
     * Whether the row [id] has every address and every part of [message] at its full length. Null when that cannot
     * be told just now.
     */
    fun isWhole(
        id: Long,
        message: OutgoingPicture,
    ): Boolean?

    /**
     * Moves the send request [id] of [transactionId] to [box], which is sent, outbox or failed. A [subId] is
     * written as the row's SIM too. True only when that one row changed.
     */
    fun setBox(
        id: Long,
        transactionId: String,
        box: MessageBox,
        subId: Int? = null,
    ): Boolean

    /** True when no send request [id] of [transactionId] is left. */
    fun delete(
        id: Long,
        transactionId: String,
    ): Boolean

    fun outboxRows(): StoreAnswer<List<PictureOutboxRow>>
}
