// The held messages that are still owed their own alert (DATA-19 step 3).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.messaging.alert.AlertContent

internal class HeldDue(
    private val parts: ReceiveParts,
    private val notices: () -> HeldNotices,
    private val memory: HoldMemory,
) {
    /** Not alerted, and with no row that would be alerted instead. */
    fun messages(): List<SavedMessage> =
        receiving { parts.heldFiles().list() }
            .orEmpty()
            .filterNot { it.isAlerted || it.isStored || it.id in memory.rows }
            .mapNotNull(::savedOf)

    private fun savedOf(file: HeldFile): SavedMessage? {
        val kept = Kept.InFile(file.id)
        return when (val message = file.message) {
            is HeldMessage.Sms -> {
                val sms = message.sms
                SavedMessage(kept, sms.sender, sms.body, sms.subId, sms.arrivedAtMs, sms.sentAtMs, AlertContent.TEXT)
            }

            // A copy of the parts of a message that is alerted on its own.
            is HeldMessage.RawSms -> {
                if (message.isCopy) {
                    null
                } else {
                    unread(kept, message.subId, message.arrivedAtMs, AlertContent.UNREADABLE)
                }
            }

            is HeldMessage.Notice -> {
                val sender = receiving { notices().read(message) }?.sender
                val content =
                    if (message.isReadable) AlertContent.PICTURE_WAITING else AlertContent.UNREADABLE_PICTURE
                unread(kept, message.subId, message.arrivedAtMs, content, sender)
            }
        }
    }

    private fun unread(
        kept: Kept,
        subId: Int?,
        arrivedAtMs: Long,
        content: AlertContent,
        sender: String? = null,
    ) = SavedMessage(kept, sender, null, subId, arrivedAtMs, null, content)
}
