package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.MessageRef

/** The notice of a picture message, as Android's store keeps it. */
@Suppress("LongParameterList") // One for each thing written.
class Notice(
    val transactionId: String,
    val contentLocation: String,
    val sender: String?,
    val subject: String?,
    val subId: Int?,
    val expiresAtSeconds: Long?,
    val size: Long?,
) {
    override fun toString() = "Notice(content hidden)"
}

/** Android's store as receiving a picture message uses it. No call takes a lock, opens a database or throws. */
interface PictureStore {
    /**
     * Saves a notice, unread and unseen, and then its sender. Its id, or 0 when the store refused it. As
     * [ReceiveStore.insert], it tries even without the role. An id with no sender written is still an id.
     */
    fun insertNotice(
        notice: Notice,
        arrivedAtMs: Long,
    ): Long

    /**
     * The inbox notices with the transaction id, content location and SIM of [notice]. With no [arrivedAtMs]
     * those that have not expired, which a repeat is one of; with it those of that very second, expired or not.
     * A [notice] whose SIM Android did not say matches any.
     */
    fun findNotice(
        notice: Notice,
        arrivedAtMs: Long? = null,
    ): StoreAnswer<List<Long>>

    /**
     * The inbox rows of [notice] dated [sinceMs] or later: the notice itself, expired or not, or the message
     * fetched from it, which carries its [NoticeOrigin]. For the second announcement of a notice, whose row may
     * be gone by then.
     */
    fun findArrived(
        notice: Notice,
        sinceMs: Long,
    ): StoreAnswer<List<Long>>

    /** As [ReceiveStore.setSeen]. */
    fun setSeen(
        ref: MessageRef,
        dateMs: Long,
        seen: Boolean,
    ): Boolean

    /** False when not, and when the store cannot be asked. */
    fun isSeen(id: Long): Boolean

    /** Writes the sender of a notice that has none. True when the row has one now. */
    fun addSender(
        id: Long,
        sender: String,
    ): Boolean

    /**
     * Gives each notice that was left with no sender, between its two writes, the sender its thread was made
     * for. How many got one.
     */
    fun finishSenders(): Int
}
