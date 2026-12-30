// The parts and subject of a fetched message as Android's store takes them. All of it comes from the network.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.store.FetchedPart
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsPart
import java.util.Locale

/*
 * Android names a part's file PART_<time>_<last piece of its content location> and refuses the part when the file
 * cannot be made, at 255 bytes. Names are cut well below that.
 */
private const val MAX_NAME_BYTES = 100
private const val MAX_EXTENSION_BYTES = 16

/** A longer text has no row: the store makes no file for these two types, and a row that large is not read back. */
private const val MAX_TEXT_BYTES = 512 * 1024
private const val MAX_SUBJECT_CHARACTERS = 1_000

private const val PLAIN_TEXT = "text/plain"
private const val LAYOUT = "application/smil"
private const val FILE = "application/octet-stream"

internal fun fitSubject(subject: String?): String? =
    subject?.let {
        val count = it.codePointCount(0, it.length)
        if (count <= MAX_SUBJECT_CHARACTERS) it else it.substring(0, it.offsetByCodePoints(0, MAX_SUBJECT_CHARACTERS))
    }

/**
 * One part for each, but a text or layout too long for a row: that is kept whole as a file, named
 * `full-text-<n>.txt` or `full-layout-<n>.smil`, and a text has before it a text part with the same name that holds
 * as much of its beginning as fits. A screen tells by the name that there is more.
 */
internal fun fetchedParts(parts: List<MmsPart>): List<FetchedPart> = parts.flatMapIndexed(::fetchedPart)

private fun fetchedPart(
    index: Int,
    part: MmsPart,
): List<FetchedPart> {
    val type = part.contentType.lowercase(Locale.ROOT)
    val isRow = type == PLAIN_TEXT || type == LAYOUT
    val text = if (isRow) part.text else null
    if (isRow && maxOf(part.data.size, text.orEmpty().toByteArray().size) > MAX_TEXT_BYTES) {
        return tooLong(index, type, part, text.orEmpty())
    }
    return listOf(
        FetchedPart(
            contentType = type,
            data = part.data,
            text = text,
            name = safeName(part.name),
            contentId = part.contentId,
            contentLocation = safeName(part.contentLocation),
        ),
    )
}

private fun tooLong(
    index: Int,
    type: String,
    part: MmsPart,
    text: String,
): List<FetchedPart> {
    val isText = type == PLAIN_TEXT
    val name = if (isText) "full-text-$index.txt" else "full-layout-$index.smil"
    val file = FetchedPart(FILE, part.data, null, name, part.contentId, name)
    if (!isText) return listOf(file)
    val beginning = text.cutToBytes(MAX_TEXT_BYTES)
    return listOf(FetchedPart(type, beginning.toByteArray(), beginning, name, null, name), file)
}

/** The last piece of a path, with nothing a file name cannot hold, cut with its extension kept. Null for none. */
private fun safeName(raw: String?): String? =
    raw
        ?.substringAfterLast('/')
        ?.substringAfterLast('\\')
        ?.filterNot { it.isISOControl() }
        ?.takeUnless { it.isBlank() || it == "." || it == ".." }
        ?.let(::cutName)

private fun cutName(name: String): String {
    if (name.toByteArray().size <= MAX_NAME_BYTES) return name
    val dot = name.lastIndexOf('.')
    val extension =
        name
            .substring(if (dot > 0) dot else name.length)
            .takeIf { it.toByteArray().size <= MAX_EXTENSION_BYTES }
            .orEmpty()
    return name.dropLast(extension.length).cutToBytes(MAX_NAME_BYTES - extension.toByteArray().size) + extension
}

/** As many whole characters as fit in [bytes] of UTF-8. */
private fun String.cutToBytes(bytes: Int): String {
    var used = 0
    var end = 0
    while (end < length) {
        val point = codePointAt(end)
        used += utf8Length(point)
        if (used > bytes) break
        end += Character.charCount(point)
    }
    return substring(0, end)
}

private const val ONE_BYTE_END = 0x80
private const val TWO_BYTE_END = 0x800
private const val THREE_BYTE_END = 0x10000

@Suppress("MagicNumber") // The number of bytes is the value itself.
private fun utf8Length(point: Int): Int =
    when {
        point < ONE_BYTE_END -> 1
        point < TWO_BYTE_END -> 2
        point < THREE_BYTE_END -> 3
        else -> 4
    }
