package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendDao
import com.itoolverse.sabsorted.data.user.SendRow
import java.util.concurrent.atomic.AtomicLong

/**
 * What sending does with drafts. A save of the box can arrive after its text was sent or after other text was
 * given back to it, so each save carries the mark taken when the box was read. Used under the send lock, but for
 * [mark].
 */
internal class Drafts(
    private val records: SendRecords,
    private val clock: () -> Long,
) {
    private class Back(
        val mark: Long,
        val text: String,
    )

    private val order = AtomicLong()
    private val taken = HashMap<String, Long>()
    private val givenBack = HashMap<String, Back>()

    fun mark(): Long = order.incrementAndGet()

    /** The text of [chatKey] went into a send: what was read from the box before now is in it. */
    fun taken(chatKey: String) {
        taken[chatKey] = mark()
        givenBack.remove(chatKey)
    }

    /** False when the save was dropped or could not be written. */
    suspend fun save(
        mark: Long,
        draft: DraftRow,
    ): Boolean {
        if (mark < (taken[draft.chatKey] ?: 0)) return false
        // A box read before text was given back does not show it, and must not write over it.
        val back = givenBack[draft.chatKey]?.takeIf { mark < it.mark }
        val row = if (back == null) draft else draft.withBody(joined(back.text, draft.body))
        return records.change { dao ->
            if (row.body.isEmpty() && row.attachmentFiles == null) dao.deleteDraft(row.chatKey) else dao.putDraft(row)
        } != null
    }

    /** Puts the text of [sends], one message, before what the box holds now. Call inside a transaction. */
    suspend fun putBack(
        dao: SendDao,
        sends: List<SendRow>,
    ) {
        val first = sends.first()
        val newer = dao.draft(first.chatKey)
        dao.putDraft(
            DraftRow(
                chatKey = first.chatKey,
                recipients = newer?.recipients ?: sends.joinToString("\n") { it.recipient },
                body = joined(first.body.orEmpty(), newer?.body.orEmpty()),
                attachmentFiles = newer?.attachmentFiles,
                simSlot = newer?.simSlot ?: first.simSlot,
                updatedAt = clock(),
            ),
        )
    }

    /** After the transaction of [putBack] has committed. */
    fun gaveBack(
        chatKey: String,
        text: String,
    ) {
        givenBack[chatKey] = Back(mark(), text)
    }

    private fun joined(
        returned: String,
        newer: String,
    ) = if (newer.isEmpty()) returned else "$returned\n$newer"

    private fun DraftRow.withBody(body: String) =
        DraftRow(chatKey, recipients, body, attachmentFiles, simSlot, updatedAt)
}
