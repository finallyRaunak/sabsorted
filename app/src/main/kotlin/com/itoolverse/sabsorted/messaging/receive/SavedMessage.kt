package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertKey

/** Where a received message is now. */
sealed interface Kept {
    class Row(
        val ref: MessageRef,
    ) : Kept

    class InFile(
        val id: String,
    ) : Kept

    /** Neither took it: its alert is the last copy. */
    data object Nowhere : Kept
}

/** What became of a delivery. [lastCopy] is empty unless the message could not be kept. */
class Delivered(
    val kept: Kept,
    val lastCopy: List<AlertKey.LastCopy>,
)

/** The chat of a message with several people in it. [key] is null where the people cannot be read. */
class Chat(
    val key: String?,
) {
    override fun toString() = "Chat(content hidden)"
}

/**
 * What an alert is made from, once a message has been saved, held or given up. [arrivedAtMs] of a saved one is
 * the date of its row. [body] is null for a picture message and for one that cannot be read.
 */
@Suppress("LongParameterList") // What an alert is made from.
class SavedMessage(
    val kept: Kept,
    val sender: String?,
    val body: String?,
    val subId: Int?,
    val arrivedAtMs: Long,
    val sentAtMs: Long?,
    val content: AlertContent,
    /** Of a downloaded picture message; null where the sender alone says which chat it is. */
    val chat: Chat? = null,
) {
    fun with(chat: Chat) = SavedMessage(kept, sender, body, subId, arrivedAtMs, sentAtMs, content, chat)

    override fun toString() = "SavedMessage($content, content hidden)"
}
