package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.MessageRef

/** An incoming message of Android's store with no alert recorded for it. */
@Suppress("LongParameterList") // One value for each thing an alert is made from.
class UnseenRow(
    val ref: MessageRef,
    /** Null when the row has none, or it could not be read. */
    val sender: String?,
    /** Always null for a picture message. */
    val body: String?,
    /** Android's `date`, of a picture message in whole seconds times 1000. */
    val dateMs: Long,
    /** Null when the network gave none. */
    val sentMs: Long?,
    val subId: Int?,
    /** The app that inserted the row, as Android tells it. */
    val creator: String?,
)

/**
 * Android's store as the receive path uses it (DATA-15 to DATA-19). No call takes a lock, opens a database or
 * throws. Every call but [insert] checks the SMS role and the permission first. Nothing here changes `read`.
 */
interface ReceiveStore {
    /**
     * Sets `seen` of the message with this id and date, both in one condition: Android can give an id to another
     * message. [dateMs] is as [UnseenRow.dateMs]. False when no row was changed.
     */
    fun setSeen(
        ref: MessageRef,
        dateMs: Long,
        seen: Boolean,
    ): Boolean

    /**
     * Saves a received SMS, unread and unseen. Its id, or 0 when the store refused it. It tries even without
     * the role or the permission: a save is never given up on a check.
     */
    fun insert(sms: NewSms): Long

    /**
     * The ids of the inbox SMS with exactly this sender, text, sent time and SIM that arrived at or after
     * [sinceMs]. A message with no sent time matches rows with none.
     */
    fun findSms(
        sms: NewSms,
        sinceMs: Long,
    ): StoreAnswer<List<Long>>

    /**
     * Whether another inbox row than [ref] has the same sender, text and sent time and is `seen`. False when in
     * doubt, when the message has no sent time and when the store cannot be asked.
     */
    fun isRepeat(
        ref: MessageRef,
        sms: NewSms,
    ): Boolean

    /**
     * The inbox SMS and picture messages that are unseen and unread, and arrived or were sent at or after
     * [sinceMs]. A row sent since then is given even when it is dated earlier, as with a phone clock that was
     * behind: the caller decides which of the two times counts.
     */
    fun unseen(sinceMs: Long): StoreAnswer<List<UnseenRow>>

    /** The app that inserted the message, null when the store does not tell it or cannot be asked. */
    fun creatorOf(ref: MessageRef): String?
}
