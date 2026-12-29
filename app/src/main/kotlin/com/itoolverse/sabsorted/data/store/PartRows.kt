// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The parts of a picture message. Nothing here touches Android.

package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.StoredPart
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

private const val BUFFER_BYTES = 64 * 1024
internal const val TEXT_TYPE = "text/plain"
private const val LAYOUT_TYPE = "application/smil"

/** A row of the part table. [text] is null for a part that is kept in a file. */
internal class PartRow(
    val id: Long,
    val sequence: Long?,
    val contentType: String?,
    val text: String?,
)

internal fun partRow(row: Row) = PartRow(row.id, row.number("seq"), row.text("ct"), row.text("text"))

/** The parts in their order. [open] gives the bytes of a part that is kept in a file, by its row id. */
internal fun storedParts(
    rows: List<PartRow>,
    open: (Long) -> InputStream?,
): List<StoredPart> =
    rows
        .sortedWith(compareBy<PartRow, Long?>(nullsFirst()) { it.sequence }.thenBy { it.id })
        .mapIndexed { index, row -> storedPart(index, row, open) }

private fun storedPart(
    index: Int,
    row: PartRow,
    open: (Long) -> InputStream?,
): StoredPart {
    val contentType = row.contentType.orEmpty()
    val mimeType = mimeType(contentType)
    // The store keeps the layout as text and nothing of it is content, so it is never opened.
    val text = if (mimeType == LAYOUT_TYPE) row.text.orEmpty() else row.text.takeIf { mimeType == TEXT_TYPE }
    if (text != null) {
        return StoredPart(index, contentType, text, text.toByteArray().size.toLong(), null)
    }
    // Other kinds of text, such as HTML, are kept in the text column too and have no file.
    val hashed = hashOf { row.text?.toByteArray()?.inputStream() ?: open(row.id) }
    return StoredPart(index, contentType, null, hashed?.first ?: 0, hashed?.second)
}

/** Length and SHA-256 of a stream, read 64 KB at a time; null when it cannot be read to its end. */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message may name a file of the message.
private fun hashOf(open: () -> InputStream?): Pair<Long, String>? =
    try {
        open()?.use(::drain)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

private fun drain(stream: InputStream): Pair<Long, String> {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(BUFFER_BYTES)
    var length = 0L
    var read = stream.read(buffer)
    while (read >= 0) {
        digest.update(buffer, 0, read)
        length += read
        read = stream.read(buffer)
    }
    return length to digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
}

internal fun mimeType(contentType: String) = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
