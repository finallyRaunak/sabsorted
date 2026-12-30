package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef

/** One SMS to one person as its row holds it. [subId] is null when no SIM is named. */
class OutgoingSms(
    val address: String,
    val body: String,
    val dateMs: Long,
    val subId: Int?,
) {
    override fun toString() = "OutgoingSms(content hidden)"
}

/**
 * What sending writes to Android's store and reads from it. Every call checks the SMS role and the permission,
 * blocks its thread and throws nothing. "Sent side" is the sent, outbox, failed and queued boxes.
 */
interface SendStore {
    /** A new row in the failed box, read and seen. Its id, or 0 when it was not written. */
    fun insertFailed(sms: OutgoingSms): Long

    /** Every sent-side row with exactly this address, text, date and SIM, by id. */
    fun find(sms: OutgoingSms): StoreAnswer<List<Long>>

    /**
     * Moves the sent-side row of [ref] dated [dateMs] to [box], which is sent, outbox or failed. True only when
     * that one row changed.
     */
    fun setBox(
        ref: MessageRef,
        dateMs: Long,
        box: MessageBox,
    ): Boolean

    /**
     * Deletes the row of [ref] only where it still has the address, text and date of [sms], in any box. True when
     * that message is no longer at that id, whether it was deleted now or was gone before; false when it stays.
     */
    fun delete(
        ref: MessageRef,
        sms: OutgoingSms,
    ): StoreAnswer<Boolean>

    fun outboxRows(): StoreAnswer<List<MessageRef>>
}
