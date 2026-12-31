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

/** A row of the outbox, with the date that [SendStore.setBox] and a read of it go by. */
class OutboxRow(
    val ref: MessageRef,
    val dateMs: Long,
)

/** A draft in Android's store. SabSorted writes none, so another app left it. [address] is empty where none is told. */
class StoreDraft(
    val id: Long,
    val threadId: Long?,
    val address: String,
    val body: String,
    val dateMs: Long,
    val subId: Int?,
) {
    override fun toString() = "StoreDraft(content hidden)"
}

/**
 * What sending writes to Android's store and reads from it. Every call checks the SMS role and the permission,
 * blocks its thread and throws nothing. "Sent side" is the sent, outbox, failed and queued boxes.
 */
interface SendStore {
    /**
     * A new row in the failed box, read and seen. Its id, or 0 when it is not known to be written: ask [find]
     * before inserting again, since a write can fail after the row is there.
     */
    fun insertFailed(sms: OutgoingSms): Long

    /** Every sent-side row with exactly this address, text, date and SIM, by id. */
    fun find(sms: OutgoingSms): StoreAnswer<List<Long>>

    /** As [find] on whatever SIM, for a message saved before the SIM of its chat was settled again. */
    fun findOnAnySim(sms: OutgoingSms): StoreAnswer<List<Long>>

    /**
     * Moves the sent-side row of [ref] to [box], which is sent, outbox or failed, only where it still has the
     * address, text and date of [sms]. A [subId] is written as the row's SIM too; null leaves the SIM as it is.
     * True only when that one row changed.
     */
    fun setBox(
        ref: MessageRef,
        sms: OutgoingSms,
        box: MessageBox,
        subId: Int? = null,
    ): Boolean

    /**
     * Deletes the row of [ref] only where it still has the address, text and date of [sms], in any box. True when
     * that message is no longer at that id, whether it was deleted now or was gone before; false when it stays.
     */
    fun delete(
        ref: MessageRef,
        sms: OutgoingSms,
    ): StoreAnswer<Boolean>

    fun outboxRows(): StoreAnswer<List<OutboxRow>>

    /** Every SMS draft, newest first. */
    fun drafts(): StoreAnswer<List<StoreDraft>>

    /** As [delete], and only while the row is still a draft: one that was sent since is left alone. */
    fun deleteDraft(
        ref: MessageRef,
        sms: OutgoingSms,
    ): StoreAnswer<Boolean>
}
