// The subject of a picture message. Nothing here touches Android.

package com.itoolverse.sabsorted.data.store

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

// The charset numbers a subject can carry, as Android's picture message code names them.
@Suppress("MagicNumber") // Each number stands beside its name.
private val CHARSETS =
    mapOf(
        3L to "US-ASCII",
        4L to "ISO-8859-1",
        5L to "ISO-8859-2",
        6L to "ISO-8859-3",
        7L to "ISO-8859-4",
        8L to "ISO-8859-5",
        9L to "ISO-8859-6",
        10L to "ISO-8859-7",
        11L to "ISO-8859-8",
        12L to "ISO-8859-9",
        17L to "Shift_JIS",
        18L to "EUC-JP",
        38L to "EUC-KR",
        106L to "UTF-8",
        113L to "GBK",
        114L to "GB18030",
        1_000L to "UTF-16BE",
        1_013L to "UTF-16BE",
        1_014L to "UTF-16LE",
        1_015L to "UTF-16",
        2_026L to "Big5",
        2_252L to "windows-1252",
    )

/** The name of the character set with this number, null for one nobody here knows. */
internal fun charsetNameOf(number: Long): String? = CHARSETS[number]?.takeIf { Charset.isSupported(it) }

/**
 * The store keeps a subject as its bytes read one to a character, beside the number of their charset. A
 * subject that cannot be turned back is given as it is stored.
 */
internal fun subjectOf(
    stored: String?,
    charset: Long?,
): String? {
    // A character above 255 was never a byte: whoever wrote it stored the text itself.
    if (stored == null || stored.any { it.code > UByte.MAX_VALUE.toInt() }) return stored
    val bytes = stored.toByteArray(Charsets.ISO_8859_1)
    val name = charset?.let(::charsetNameOf)
    return when {
        charset == null || charset == 0L -> utf8Of(bytes) ?: stored
        name == null -> stored
        else -> String(bytes, Charset.forName(name))
    }
}

@Suppress("SwallowedException") // Its message could quote the subject.
private fun utf8Of(bytes: ByteArray): String? =
    try {
        Charsets.UTF_8
            .newDecoder()
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: CharacterCodingException) {
        null
    }
