// A message that may hold a late code, and what it did before.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.sync.textOf
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertKey

/** A message to alert, with what its alert is made from. */
internal class Late(
    val message: StoredMessage,
    val saved: SavedMessage,
    val heard: Heard?,
) {
    val ref get() = message.ref
    val key get() = AlertKey.Row(message.ref, message.dateMs)
}

// With no sent time two equal messages cannot be told from one delivered twice.
internal fun deliveryOf(message: StoredMessage): Any {
    val sent = message.dateSentMs?.takeIf { it > 0 } ?: return message.ref
    return listOf(message.sender, textOf(message), sent)
}

/** What is known of what a message has sounded as before. */
internal class LateHistory(
    private val parts: ReceiveParts,
    private val alerted: AlertMemory,
    private val holdMemory: HoldMemory,
    private val checks: BoundedCheck,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
    suspend fun of(message: StoredMessage): Late {
        val isSms = message.ref.kind == MessageKind.SMS
        val saved =
            SavedMessage(
                Kept.Row(message.ref),
                message.sender,
                textOf(message),
                message.subId,
                message.dateMs,
                message.dateSentMs.takeIf { isSms },
                AlertContent.TEXT,
                if (isSms) null else wholeChat(message, parts, ownNumbers),
            )
        return Late(message, saved, heardOf(message, saved))
    }

    // One that was held was alerted under the tag of its file, before it had a row. One the quick check took for
    // a code showed on the codes channel then, which a later process still knows from the file's mark, unless it
    // may have made no sound.
    private fun heardOf(
        message: StoredMessage,
        saved: SavedMessage,
    ): Heard? {
        val file =
            synchronized(holdMemory) {
                holdMemory.rows.entries.firstOrNull {
                    it.value.ref == message.ref && it.value.dateMs == message.dateMs
                }
            }
        val wasCode = file?.value?.wasAlerted == true && parts.wasHeardAsCode(saved, checks)
        return listOfNotNull(
            Heard.ON_CODES.takeIf { wasCode },
            alerted.of(AlertKey.Row(message.ref, message.dateMs)),
            file?.let { alerted.of(AlertKey.Held(it.key)) },
        ).maxOrNull()
    }
}
