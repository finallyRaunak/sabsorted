// The body of a picture message: its content type and its parts.

package com.itoolverse.sabsorted.messaging.mms.pdu

import java.util.Base64

private const val LENGTH_QUOTE = 31
private const val HIGH_BIT = 0x80

/** A part takes at least this many octets: two lengths and a content type. */
private const val SMALLEST_PART = 3

/** A part within a part is followed this far. Deeper, it is kept as the bytes it is. */
private const val MAX_DEPTH = 3

/** More than any phone writes. Each part costs rows in the store. */
private const val MAX_PARTS = 200

internal class ContentType(
    val name: String,
    val charset: Int? = null,
    val fileName: String? = null,
) {
    val isMultipart get() = name.startsWith("multipart/") || name.startsWith("application/vnd.wap.multipart.")
}

private fun WspInput.isNumber() = peek() >= HIGH_BIT || peek() <= LENGTH_QUOTE

private fun WspInput.latinText() = String(text(), Charsets.ISO_8859_1)

private fun WspInput.mediaType(): String =
    if (isNumber()) {
        CONTENT_TYPES.getOrNull(integer().toInt()) ?: UNKNOWN_TYPE
    } else {
        latinText()
    }

internal fun WspInput.contentType(): ContentType {
    if (peek() > LENGTH_QUOTE) return ContentType(mediaType())
    val value = slice(valueLength())
    val name = value.mediaType()
    var charset: Int? = null
    var fileName: String? = null
    // The parameters are extras: one that cannot be read leaves the type as it is.
    readOrNull {
        while (!value.done) {
            val token = if (value.isNumber()) value.integer().toInt() else null.also { value.text() }
            when (token) {
                Parameter.CHARSET -> {
                    charset = value.value().charsetNumber()
                }

                Parameter.NAME, Parameter.NAME_1_4, Parameter.FILENAME, Parameter.FILENAME_1_4 -> {
                    fileName = value.stringValue().encodedString()
                }

                Parameter.START, Parameter.START_1_4 -> {
                    value.stringValue()
                }

                else -> {
                    value.value()
                }
            }
        }
    }
    return ContentType(name, charset, fileName)
}

// A number, or else the name of the set.
private fun WspInput.charsetNumber(): Int? =
    if (isNumber()) {
        integer().toInt()
    } else {
        UTF_8_NUMBER.takeIf { latinText().equals("utf-8", ignoreCase = true) }
    }

/** Every part must be there in full, so that a message cut short is not taken for a whole one. */
internal fun WspInput.parts(depth: Int = 1): List<MmsPart> {
    val count = uintvar()
    // A count beyond what is left is a lie, and is refused before anything is made for it. No parts with bytes
    // left is no whole message either.
    if (count > left / SMALLEST_PART || (count == 0L && !done)) malformed()
    val parts = mutableListOf<MmsPart>()
    repeat(count.toInt()) {
        val headersLength = uintvar()
        val dataLength = uintvar()
        val headers = slice(headersLength)
        parts += part(headers, slice(dataLength).bytes(), depth)
        if (parts.size > MAX_PARTS) malformed()
    }
    return parts
}

private class PartHeaders {
    var location: String? = null
    var contentId: String? = null
    var isBase64 = false
}

private fun part(
    headers: WspInput,
    data: ByteArray,
    depth: Int,
): List<MmsPart> {
    val type = readOrNull { headers.contentType() } ?: ContentType(UNKNOWN_TYPE)
    if (type.isMultipart && depth < MAX_DEPTH) {
        // Taken apart only where that keeps every byte: there are parts, and nothing is left after them.
        val inner = WspInput(data)
        readOrNull { inner.parts(depth + 1) }?.takeIf { it.isNotEmpty() && inner.done }?.let { return it }
    }
    val read = PartHeaders()
    readOrNull { while (!headers.done) headers.partHeader(read) }
    val bytes = if (read.isBase64) fromBase64(data) else data
    return listOf(MmsPart(type.name, bytes, type.charset, read.location, read.contentId, type.fileName))
}

private fun WspInput.partHeader(into: PartHeaders) {
    if (peek() < HIGH_BIT) {
        val name = latinText()
        val value = stringValue()
        if (name.equals("Content-Transfer-Encoding", ignoreCase = true)) {
            into.isBase64 = value.latinText().equals("base64", ignoreCase = true)
        }
        return
    }
    when (octet()) {
        PartHeader.CONTENT_LOCATION -> {
            into.location = stringValue().encodedString()
        }

        // A quoted string, which opens with a quotation mark.
        PartHeader.CONTENT_ID -> {
            into.contentId = stringValue().encodedString().removePrefix("\"")
        }

        else -> {
            value()
        }
    }
}

// What is not base64 after all is kept as it came.
@Suppress("SwallowedException") // Its message could quote the part.
private fun fromBase64(data: ByteArray): ByteArray =
    try {
        Base64.getMimeDecoder().decode(data)
    } catch (e: IllegalArgumentException) {
        data
    }

/** Null when the bytes cannot be read. */
@Suppress("SwallowedException") // It carries nothing.
internal inline fun <T> readOrNull(read: () -> T): T? =
    try {
        read()
    } catch (e: Malformed) {
        null
    }
