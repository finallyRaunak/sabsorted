// The text of a picture message, from its bytes and the number of their character set.

package com.itoolverse.sabsorted.messaging.mms.pdu

import com.itoolverse.sabsorted.data.store.charsetNameOf
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

private const val US_ASCII_NUMBER = 3
private const val BOM_HIGH = 0xFE.toByte()
private const val BOM_LOW = 0xFF.toByte()

/**
 * For a set nobody here knows, and for none, nothing is lost: UTF-8 when the bytes are that, else one character
 * for each byte. What says it is ASCII and has bytes beyond it is read the same way.
 */
internal fun decodeText(
    bytes: ByteArray,
    charset: Int?,
): String {
    val name = charset?.takeIf { it != US_ASCII_NUMBER }?.let { charsetNameOf(it.toLong()) }
    return when {
        name == null -> strictUtf8(bytes) ?: String(bytes, Charsets.ISO_8859_1)
        name.startsWith("UTF-16") && hasByteOrderMark(bytes) -> String(bytes, Charsets.UTF_16)
        else -> String(bytes, Charset.forName(name))
    }
}

internal fun isTwoByte(charset: Int) = charsetNameOf(charset.toLong())?.startsWith("UTF-16") == true

private fun hasByteOrderMark(bytes: ByteArray) =
    bytes.size > 1 &&
        ((bytes[0] == BOM_HIGH && bytes[1] == BOM_LOW) || (bytes[0] == BOM_LOW && bytes[1] == BOM_HIGH))

@Suppress("SwallowedException") // Its message could quote the text.
private fun strictUtf8(bytes: ByteArray): String? =
    try {
        Charsets.UTF_8
            .newDecoder()
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: CharacterCodingException) {
        null
    }
