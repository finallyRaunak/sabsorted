package com.itoolverse.sabsorted.messaging.send

import java.io.ByteArrayOutputStream

private const val MOST_LINK = 200_000
private val SCHEMES = setOf("sms", "smsto", "mms", "mmsto")
private val KEY = Regex("[A-Za-z][A-Za-z_-]*")
private const val HEX = 16

/** The `%` and its two digits. */
private const val ESCAPE = 3

/** An `sms:`, `smsto:`, `mms:` or `mmsto:` link, decoded. [recipients] are as written, one by one. */
internal class ComposeLink(
    val recipients: List<String>,
    val body: String,
    val subject: String,
    val isPathCut: Boolean,
    val isQueryCut: Boolean,
) {
    override fun toString() = "ComposeLink(content hidden)"
}

/** Null when [link] is none of those. */
internal fun readLink(link: String?): ComposeLink? {
    val scheme = link?.substringBefore(':', "")?.lowercase()
    if (scheme !in SCHEMES) return null
    val rest =
        link
            .orEmpty()
            .take(MOST_LINK)
            .substring(scheme.orEmpty().length + 1)
            .removePrefix("//")
    val isCut = link.orEmpty().length > MOST_LINK
    val hasQuery = '?' in rest
    val isPathCut = isCut && !hasQuery
    val named = percentDecoded(rest.substringBefore('?')).split(',', ';')
    val query = parameters(rest.substringAfter('?', ""))
    return ComposeLink(
        // Half a number is another number.
        recipients = if (isPathCut) named.dropLast(1) else named,
        body = percentDecoded(query["body"].orEmpty()),
        subject = percentDecoded(query["subject"].orEmpty()),
        isPathCut = isPathCut,
        isQueryCut = isCut && hasQuery,
    )
}

// An & that was not encoded is part of the value before it: taken for a new one, it would cut the text.
private fun parameters(query: String): Map<String, String> {
    val all = mutableListOf<Pair<String, StringBuilder>>()
    query.split('&').forEach { piece ->
        val key = piece.substringBefore('=', "")
        if (KEY.matches(key)) {
            all += key.lowercase() to StringBuilder(piece.substringAfter('='))
        } else {
            all
                .lastOrNull()
                ?.second
                ?.append('&')
                ?.append(piece)
        }
    }
    // The first of each name counts.
    return all.asReversed().associate { it.first to it.second.toString() }
}

/** `%XX` as a byte of UTF-8. A `+` stays a plus, and a `%` that begins no byte stays as written. */
internal fun percentDecoded(written: String): String {
    if ('%' !in written) return written
    val bytes = ByteArrayOutputStream(written.length)
    var from = 0
    var at = written.indexOf('%')
    while (at >= 0) {
        val byte = byteAt(written, at + 1)
        if (byte != null) {
            bytes.write(written.substring(from, at).toByteArray())
            bytes.write(byte)
            from = at + ESCAPE
        }
        at = written.indexOf('%', if (byte != null) from else at + 1)
    }
    bytes.write(written.substring(from).toByteArray())
    return bytes.toByteArray().decodeToString()
}

private fun byteAt(
    text: String,
    at: Int,
): Int? {
    val high = text.getOrNull(at)?.digitToIntOrNull(HEX)
    val low = text.getOrNull(at + 1)?.digitToIntOrNull(HEX)
    return if (high == null || low == null) null else high * HEX + low
}
