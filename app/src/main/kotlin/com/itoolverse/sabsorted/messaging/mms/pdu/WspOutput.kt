// Writing the value encodings of WAP-230-WSP, section 8.4.

package com.itoolverse.sabsorted.messaging.mms.pdu

import java.io.ByteArrayOutputStream

private const val SHORT_LENGTH_MAX = 30
private const val LENGTH_QUOTE = 31
private const val TEXT_QUOTE = 0x7F
private const val HIGH_BIT = 0x80
private const val LOW_BITS = 0x7F
private const val BITS_PER_UINTVAR = 7
private const val UINTVAR_OCTETS = 5
private const val QUOTED_STRING = '"'
private const val OCTET = 0xFF

@Suppress("TooManyFunctions") // One for each way the format writes a value.
internal class WspOutput {
    private val out = ByteArrayOutputStream()

    fun octets(vararg values: Int) = values.forEach(out::write)

    /** A number below 128 in one octet. */
    fun shortInteger(value: Int) = octets(value or HIGH_BIT)

    fun raw(value: ByteArray) = out.write(value, 0, value.size)

    /** A Text-string. A NUL would end it early, so none goes in. */
    fun text(value: ByteArray) {
        if (value.isNotEmpty() && value[0] < 0) octets(TEXT_QUOTE)
        value.forEach { if (it != 0.toByte()) out.write(it.toInt()) }
        octets(0)
    }

    /** One byte to a character, for what was read that way. */
    fun plainText(value: String) = text(value.toByteArray(Charsets.ISO_8859_1))

    fun quotedString(value: String) {
        octets(QUOTED_STRING.code)
        value.toByteArray().forEach { if (it != 0.toByte()) out.write(it.toInt()) }
        octets(0)
    }

    /** An Encoded-string-value in UTF-8. */
    fun encodedString(value: String) {
        val inner =
            WspOutput().apply {
                shortInteger(UTF_8_NUMBER)
                text(value.toByteArray())
            }
        lengthAndValue(inner.toByteArray())
    }

    fun uintvar(value: Int) {
        var shift = BITS_PER_UINTVAR * (UINTVAR_OCTETS - 1)
        while (shift > 0 && value ushr shift == 0) shift -= BITS_PER_UINTVAR
        while (shift > 0) {
            octets(HIGH_BIT or (value ushr shift and LOW_BITS))
            shift -= BITS_PER_UINTVAR
        }
        octets(value and LOW_BITS)
    }

    /** A Long-integer: its length, then as few octets as hold it. */
    fun longInteger(value: Long) {
        var size = 1
        while (size < Long.SIZE_BYTES && value ushr Byte.SIZE_BITS * size != 0L) size++
        octets(size)
        for (index in size - 1 downTo 0) octets((value ushr Byte.SIZE_BITS * index).toInt() and OCTET)
    }

    fun lengthAndValue(value: ByteArray) {
        if (value.size <= SHORT_LENGTH_MAX) {
            octets(value.size)
        } else {
            octets(LENGTH_QUOTE)
            uintvar(value.size)
        }
        raw(value)
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}
