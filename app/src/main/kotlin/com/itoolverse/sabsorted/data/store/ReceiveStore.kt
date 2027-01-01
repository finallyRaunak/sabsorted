package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef

/** An SMS of Android's store that a look-up matched. [dateMs] is when it arrived. */
class FoundRow(
    val id: Long,
    val dateMs: Long,
    val isSeen: Boolean,
)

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
    /** A picture message that is not downloaded yet. */
    val isNotice: Boolean = false,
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

    /** `seen` of the message with this id and date. Null when there is none or the store cannot be asked. */
    fun isSeen(
        ref: MessageRef,
        dateMs: Long,
    ): Boolean?

    /**
     * Saves a received SMS, unread and unseen. Its id, or 0 when the store refused it. It tries even without
     * the role or the permission: a save is never given up on a check.
     */
    fun insert(sms: NewSms): Long

    /**
     * The inbox SMS with exactly this sender, text, sent time and SIM that arrived at or after [sinceMs]. A
     * message with no sent time matches rows with none. One whose SIM Android did not say matches any SIM, as
     * Android fills one in when it saves.
     */
    fun findSms(
        sms: NewSms,
        sinceMs: Long,
    ): StoreAnswer<List<FoundRow>>

    /** As [findSms], whatever the text. */
    fun findSmsAnyText(
        sms: NewSms,
        sinceMs: Long,
    ): StoreAnswer<List<FoundRow>>

    /**
     * Whether another inbox row than [ref] has the same sender, text and sent time and is `seen`. False when in
     * doubt, when the message has no sent time and when the store cannot be asked.
     */
    fun isRepeat(
        ref: MessageRef,
        sms: NewSms,
    ): Boolean

    /**
     * The inbox messages of [kind] that are unseen and unread, and arrived or were sent at or after [sinceMs],
     * or have an id above [aboveId] whatever their dates: with the clock behind, a message with no sent time is
     * told only by its id. The caller decides which of these counts. Asked for each kind apart, so that one
     * table that fails does not hide the other.
     */
    fun unseen(
        kind: MessageKind,
        sinceMs: Long,
        aboveId: Long? = null,
    ): StoreAnswer<List<UnseenRow>>

    /** The app that inserted the message, null when the store does not tell it or cannot be asked. */
    fun creatorOf(ref: MessageRef): String?
}
