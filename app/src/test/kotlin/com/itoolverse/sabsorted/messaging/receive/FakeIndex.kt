package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage

/**
 * derived.db as far as alerts ask it, over the store of [world]. It outlives a process. A body with "OTP" or
 * "LATE" is protected as a code: "LATE" is one the quick check does not find.
 */
internal class FakeIndex(
    private val world: CheckWorld,
) : CodeRows {
    class Row(
        val dateMs: Long,
        val isCode: Boolean,
        var isAlerted: Boolean,
        /** A body with "SCAM" is marked. */
        val isScam: Boolean = false,
        val listDateMs: Long = dateMs,
    )

    val rows = mutableMapOf<MessageRef, Row>()

    // As the app reads: nothing from a table that cannot be read.
    fun read(refs: Collection<MessageRef>): List<StoredMessage> =
        world.messages().filter {
            it.ref in refs && !(world.store.android.failsSmsQueries && it.ref.kind == MessageKind.SMS)
        }

    /** Writes the rows that are missing, as sync writes them, and gives what it wrote. */
    fun sort(refs: Collection<MessageRef>? = null): List<MessageRef> {
        val new = world.messages().filter { it.ref !in rows && (refs == null || it.ref in refs) }
        new.forEach {
            val isCode = "OTP" in it.body || "LATE" in it.body
            rows[it.ref] = Row(it.dateMs, isCode, false, "SCAM" in it.body, listDateOf(it.dateMs, it.dateSentMs))
        }
        return new.map { it.ref }
    }

    override suspend fun unalerted(
        sinceMs: Long,
        aboveSms: Long,
        aboveMms: Long,
    ) = rows
        .filter { (ref, row) ->
            row.isCode && !row.isAlerted &&
                (row.listDateMs >= sinceMs || ref.id > (if (ref.kind == MessageKind.SMS) aboveSms else aboveMms))
        }.map { (ref, row) -> CodeRow(ref, row.dateMs) }

    fun sortedAs(messages: Map<MessageRef, Long>) =
        messages
            .mapNotNull { (ref, date) ->
                rows[ref]?.takeIf { it.dateMs == date }?.let { ref to SortedAs(isScam = it.isScam, isCode = it.isCode) }
            }.toMap()

    override suspend fun setAlerted(
        ref: MessageRef,
        dateMs: Long,
    ) {
        rows[ref]?.takeIf { it.dateMs == dateMs }?.isAlerted = true
    }
}

/** What the store holds, as a full read gives it. */
internal fun CheckWorld.messages(): List<StoredMessage> =
    buildList {
        val fails = store.android.failsSmsQueries
        store.android.failsSmsQueries = false
        val senders = senders
        MessageKind.entries.forEach { kind ->
            val body = if (kind == MessageKind.SMS) "body" else null
            val columns = listOfNotNull("_id", body, "date", "date_sent", "read").toTypedArray()
            store.android.tables.messages(kind).open(columns, null, null).use {
                val unit = if (kind == MessageKind.SMS) 1 else 1_000
                while (it.next()) {
                    add(
                        StoredMessage(
                            ref = MessageRef(kind, it.row.number("_id") ?: 0),
                            box = MessageBox.INBOX,
                            parties = listOf(Party(PartyRole.FROM, senders[it.row.number("_id")] ?: SENDER)),
                            body = body?.let { _ -> it.row.text("body") }.orEmpty(),
                            dateMs = (it.row.number("date") ?: 0) * unit,
                            dateSentMs = it.row.number("date_sent")?.let { sent -> sent * unit },
                            isRead = it.row.number("read") == 1L,
                            subId = 1,
                            threadId = null,
                        ),
                    )
                }
            }
        }
        store.android.failsSmsQueries = fails
    }
