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
    private val givenBack = HashMap<String, MutableList<Back>>()

    fun mark(): Long = order.incrementAndGet()

    /**
     * The text of [chatKey] went into a send that was tapped at [tapMark]: what was read from the box before the
     * tap is in it, and so is everything given back until now.
     */
    fun taken(
        chatKey: String,
        tapMark: Long,
    ) {
        taken[chatKey] = maxOf(tapMark, taken[chatKey] ?: 0)
        givenBack.remove(chatKey)
    }

    /** False when the save was dropped or could not be written. */
    suspend fun save(
        mark: Long,
        draft: DraftRow,
    ): Boolean {
        if (mark < (taken[draft.chatKey] ?: 0)) return false
        // A box read before text was given back does not show it, and must not write over it. The draft holds what
        // came back last at its top.
        val missed = givenBack[draft.chatKey].orEmpty().filter { mark < it.mark }
        val row = draft.withBody(missed.fold(draft.body) { newer, back -> joined(back.text, newer) })
        return records.change { dao ->
            // Files are added and removed by what sends them, never by a save of the box.
            val kept = dao.draft(row.chatKey)
            val saved = if (kept == null) row else row.withFiles(kept.attachmentFiles)
            if (saved.body.isEmpty() && saved.attachmentFiles == null) {
                dao.deleteDraft(row.chatKey)
            } else {
                dao.putDraft(saved)
            }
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
                attachmentFiles =
                    listOfNotNull(first.attachmentFiles, newer?.attachmentFiles).joinToString("\n").ifEmpty { null },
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
        givenBack.getOrPut(chatKey) { mutableListOf() } += Back(mark(), text)
    }

    private fun joined(
        returned: String,
        newer: String,
    ) = listOf(returned, newer).filter { it.isNotEmpty() }.joinToString("\n")

    private fun DraftRow.withFiles(files: String?) = DraftRow(chatKey, recipients, body, files, simSlot, updatedAt)

    private fun DraftRow.withBody(body: String) =
        DraftRow(chatKey, recipients, body, attachmentFiles, simSlot, updatedAt)
}
