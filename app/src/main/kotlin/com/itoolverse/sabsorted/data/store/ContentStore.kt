// What a copy of the messages needs beside [MessageStore]: the names and bytes of the parts of a picture message,
// and where a SIM sits.

package com.itoolverse.sabsorted.data.store

import java.io.InputStream

/** One part of a picture message. [text] is what the store keeps as text, null for a part kept in a file. */
class ContentPart(
    val id: Long,
    val name: String?,
    val text: String?,
) {
    override fun toString() = "ContentPart($id)"
}

/** The slot of a SIM, from 0, and what the person calls it. Never its number. */
class SimPlace(
    val slot: Int?,
    val label: String?,
) {
    override fun toString() = "SimPlace($slot)"
}

interface ContentStore {
    /** In the order of the parts of a [com.itoolverse.sabsorted.data.model.StoredMessage], so that places fit. */
    suspend fun parts(messageId: Long): StoreAnswer<List<ContentPart>>

    /** The bytes of [part]. Blocks, and may throw or give null when they cannot be had. */
    fun open(part: ContentPart): InputStream?

    /** The picture messages that are only a notice so far: not downloaded yet. */
    suspend fun notices(): StoreAnswer<List<Long>>

    /** Null when the SIM is not in the phone or may not be asked about. */
    suspend fun sim(subId: Int): SimPlace?
}

internal val CONTENT_PART_COLUMNS = arrayOf("_id", "seq", "text", "name", "fn", "cl")

private class Sequenced(
    val sequence: Long?,
    val part: ContentPart,
)

/** Sorted as the parts of a message are read: by the store's sequence number, then by row id. */
internal fun contentParts(rows: List<Row>): List<ContentPart> =
    rows
        .map { row ->
            val name = listOf("name", "fn", "cl").firstNotNullOfOrNull { row.text(it)?.ifEmpty { null } }
            Sequenced(row.number("seq"), ContentPart(row.id, name, row.text("text")))
        }.sortedWith(compareBy<Sequenced, Long?>(nullsFirst()) { it.sequence }.thenBy { it.part.id })
        .map { it.part }
