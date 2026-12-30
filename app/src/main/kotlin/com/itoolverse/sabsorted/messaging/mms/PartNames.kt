// Names and lengths as Android's store takes them.

package com.itoolverse.sabsorted.messaging.mms

/*
 * Android names a part's file PART_<time>_<last piece of its content location> and refuses the part when the file
 * cannot be made, at 255 bytes. Names are cut well below that.
 */
private const val MAX_NAME_BYTES = 100
private const val MAX_EXTENSION_BYTES = 16

/** The last piece of a path, with nothing a file name cannot hold, cut with its extension kept. Null for none. */
internal fun safeName(raw: String?): String? =
    raw
        ?.substringAfterLast('/')
        ?.substringAfterLast('\\')
        ?.filterNot { it.isISOControl() }
        ?.takeUnless { it.isBlank() || it == "." || it == ".." }
        ?.let(::cutName)

private fun cutName(name: String): String =
    if (name.toByteArray().size <= MAX_NAME_BYTES) name else withExtension(name, "")

internal fun numbered(
    name: String,
    number: Int,
) = withExtension(name, "-$number")

/** [name] with [added] before its extension, cut to fit. */
private fun withExtension(
    name: String,
    added: String,
): String {
    val dot = name.lastIndexOf('.')
    val extension =
        name
            .substring(if (dot > 0) dot else name.length)
            .takeIf { it.toByteArray().size <= MAX_EXTENSION_BYTES }
            .orEmpty()
    val end = added + extension
    return name.dropLast(extension.length).cutToBytes(MAX_NAME_BYTES - end.toByteArray().size) + end
}

/** As many whole characters as fit in [bytes] of UTF-8. */
internal fun String.cutToBytes(bytes: Int): String {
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
