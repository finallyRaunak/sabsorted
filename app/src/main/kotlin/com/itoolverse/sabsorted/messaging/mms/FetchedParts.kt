// The parts and subject of a fetched message as Android's store takes them. All of it comes from the network.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.store.FetchedPart
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsPart
import java.util.Locale

/*
 * A longer text is not put in a row. Its strings cross binder as UTF-16, and all calls of the process share 1 MB
 * there.
 */
private const val MAX_TEXT_BYTES = 100 * 1024
private const val MAX_ID_BYTES = 200
private const val MAX_TYPE_BYTES = 200
private const val MAX_ADDRESS_BYTES = 320
private const val MAX_SUBJECT_CHARACTERS = 1_000

private const val PLAIN_TEXT = "text/plain"
private const val LAYOUT = "application/smil"
private const val HTML = "text/html"

/** Android renames the file of such a part after the last "." of its whole path, and then cannot make it. */
private const val PROTECTED = "application/vnd.oma.drm.message"
private const val FILE = "application/octet-stream"

internal fun fitSubject(subject: String?): String? =
    subject?.let {
        val count = it.codePointCount(0, it.length)
        if (count <= MAX_SUBJECT_CHARACTERS) it else it.substring(0, it.offsetByCodePoints(0, MAX_SUBJECT_CHARACTERS))
    }

internal fun fitAddress(address: String): String = address.cutToBytes(MAX_ADDRESS_BYTES)

/**
 * One part for each, but a text or layout too long for a row: that is kept whole as a file, named
 * `full-text-<n>.txt` or `full-layout-<n>.smil`, and a text or HTML has before it a part of its own type with the
 * same name that holds as much of its beginning as fits. A screen tells by the name that there is more.
 */
internal fun fetchedParts(parts: List<MmsPart>): List<FetchedPart> = apart(parts.flatMapIndexed(::fetchedPart))

private fun fetchedPart(
    index: Int,
    part: MmsPart,
): List<FetchedPart> {
    val given = part.contentType.lowercase(Locale.ROOT)
    val type = if (given == PROTECTED || given.toByteArray().size > MAX_TYPE_BYTES) FILE else given
    // Android keeps plain text, HTML and layouts in the text column.
    val isRow = type == PLAIN_TEXT || type == HTML || type == LAYOUT
    val text = if (isRow) part.text else null
    val contentId = part.contentId?.cutToBytes(MAX_ID_BYTES)
    if (isRow && maxOf(part.data.size, text.orEmpty().toByteArray().size) > MAX_TEXT_BYTES) {
        return tooLong(index, type, part.data, contentId, text.orEmpty())
    }
    return listOf(
        FetchedPart(type, part.data, text, safeName(part.name), contentId, safeName(part.contentLocation)),
    )
}

private fun tooLong(
    index: Int,
    type: String,
    data: ByteArray,
    contentId: String?,
    text: String,
): List<FetchedPart> {
    val isText = type != LAYOUT
    val name = if (isText) "full-text-$index.txt" else "full-layout-$index.smil"
    val file = FetchedPart(FILE, data, null, name, contentId, name)
    if (!isText) return listOf(file)
    val beginning = text.cutToBytes(MAX_TEXT_BYTES)
    // A location of its own, as Android makes a file for HTML though the text is in its row.
    val start = FetchedPart(type, beginning.toByteArray(), beginning, name, null, "start-text-$index.txt")
    return listOf(start, file)
}

/** Android makes a file for every part but these two, named after its location. */
private fun hasFile(part: FetchedPart) = part.contentType != PLAIN_TEXT && part.contentType != LAYOUT

/**
 * Two parts of one location, written within one millisecond, would want one file, and the second is refused. Each
 * of them gets its place in the message into its location; those with none are equal too.
 */
private fun apart(parts: List<FetchedPart>): List<FetchedPart> {
    val uses = parts.filter(::hasFile).groupingBy { it.contentLocation }.eachCount()
    val taken = uses.filterValues { it == 1 }.keys.filterNotNullTo(mutableSetOf())
    return parts.mapIndexed { index, part ->
        val location = part.contentLocation
        if (!hasFile(part) || uses[location] == 1) {
            part
        } else {
            var own = numbered(location ?: "part", index)
            while (!taken.add(own)) own = numbered(own, index)
            val name = if (location != null && part.name == location) own else part.name
            FetchedPart(part.contentType, part.data, part.text, name, part.contentId, own)
        }
    }
}
