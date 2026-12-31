// Reading the value encodings of WAP-230-WSP, section 8.4. The bytes are anyone's: every length is checked
// against what is left before anything is made from it.

package com.itoolverse.sabsorted.messaging.mms.pdu

private const val OCTET = 0xFF
private const val HIGH_BIT = 0x80
private const val LOW_BITS = 0x7F
private const val SHORT_LENGTH_MAX = 30
private const val LENGTH_QUOTE = 31
private const val TEXT_QUOTE = 0x7F
private const val UINTVAR_OCTETS = 5
private const val LONG_OCTETS = 8
private const val BITS_PER_OCTET = 8
private const val BITS_PER_UINTVAR = 7

/** What a token of RFC 2616 is made of: visible ASCII but its separators. */
private val TOKEN = ('!'..'~').toSet() - "()<>@,;:\\\"/[]?={}".toSet()

/** The bytes cannot be read. It carries nothing, so that nothing of them can reach a log. */
internal class Malformed : RuntimeException()

internal fun malformed(): Nothing = throw Malformed()

/** A place in [data], which it never reads at or past [end]. */
@Suppress("TooManyFunctions") // One for each encoding.
internal class WspInput(
    private val data: ByteArray,
    private var at: Int = 0,
    private val end: Int = data.size,
) {
    val done get() = at >= end
    val left get() = end - at

    fun peek(): Int = if (done) malformed() else data[at].toInt() and OCTET

    fun octet(): Int = peek().also { at++ }

    /** The next [count] octets on their own, so that nothing read from them can pass their end. */
    fun slice(count: Long): WspInput {
        if (count < 0 || count > left) malformed()
        val from = at
        at += count.toInt()
        return WspInput(data, from, at)
    }

    fun bytes(): ByteArray = data.copyOfRange(at, end).also { at = end }

    fun uintvar(): Long {
        var value = 0L
        repeat(UINTVAR_OCTETS) {
            val octet = octet()
            value = (value shl BITS_PER_UINTVAR) or (octet and LOW_BITS).toLong()
            if (octet < HIGH_BIT) return value
        }
        malformed()
    }

    fun valueLength(): Long {
        val first = octet()
        return when {
            first <= SHORT_LENGTH_MAX -> first.toLong()
            first == LENGTH_QUOTE -> uintvar()
            else -> malformed()
        }
    }

    fun longInteger(): Long {
        val count = octet()
        if (count > LONG_OCTETS) malformed()
        var value = 0L
        repeat(count) { value = (value shl BITS_PER_OCTET) or octet().toLong() }
        return value
    }

    /** A short integer, one octet with its top bit set, or a long one. */
    fun integer(): Long = if (peek() >= HIGH_BIT) (octet() and LOW_BITS).toLong() else longInteger()

    /** The octets of a text, without its quote and without the NUL that must end it. */
    fun text(): ByteArray {
        if (peek() == TEXT_QUOTE) at++
        var stop = at
        while (stop < end && data[stop] != 0.toByte()) stop++
        if (stop >= end) malformed()
        return data.copyOfRange(at, stop).also { at = stop + 1 }
    }

    /**
     * The next value on its own, cut by its framing alone, which its first octet tells. So a value that cannot
     * be decoded, and one nobody here knows, is stepped over all the same.
     */
    fun value(): WspInput {
        val from = at
        val first = peek()
        when {
            first <= LENGTH_QUOTE -> slice(valueLength())
            first < HIGH_BIT -> text()
            else -> at++
        }
        return WspInput(data, from, at)
    }

    /**
     * As [value] for one known to be a string. Some senders start a text above ASCII with no quote, which
     * [value] would take for a value of one octet.
     */
    fun stringValue(): WspInput {
        if (peek() <= LENGTH_QUOTE) return value()
        val from = at
        text()
        return WspInput(data, from, at)
    }

    /** Whether nothing but spaces is left. Reads nothing. */
    fun isOnlySpaces(): Boolean = (at until end).all { data[it] == ' '.code.toByte() }

    /**
     * Whether a whole header named in text stands here: a token, its NUL, and a text with its NUL. Reads nothing.
     */
    fun isAtTextHeader(): Boolean {
        var stop = at
        while (stop < end && (data[stop].toInt() and OCTET).toChar() in TOKEN) stop++
        if (stop == at || stop >= end - 1 || data[stop] != 0.toByte()) return false
        val value = stop + 1
        // A first octet of 1 to 31 would be a length, not a text.
        val isText = (data[value].toInt() and OCTET) !in 1..LENGTH_QUOTE
        return isText && (value until end).any { data[it] == 0.toByte() }
    }

    /**
     * The name of the next header as a number with its top bit set, or null for what is none: a header named in
     * text, passed over with its value, and an octet that can start no header, passed over alone as Android's
     * parser does.
     */
    fun header(): Int? {
        val first = peek()
        if (first >= HIGH_BIT) return octet()
        if (first <= LENGTH_QUOTE) {
            at++
        } else {
            text()
            stringValue()
        }
        return null
    }
}

/** An Encoded-string-value: a text, or a length, the number of a character set and a text. */
internal fun WspInput.encodedString(): String {
    if (peek() > LENGTH_QUOTE) return decodeText(text(), null)
    val value = slice(valueLength())
    return if (value.done) "" else value.textInSet()
}

private fun WspInput.textInSet(): String {
    val charset = integer().toInt()
    var bytes = bytes()
    if (bytes.size > 1 && bytes[0].toInt() == TEXT_QUOTE && bytes[1] < 0) bytes = bytes.copyOfRange(1, bytes.size)
    return decodeText(withoutEnd(bytes, charset), charset)
}

// Within a length the closing NUL may be missing. Two-byte text holds NULs of its own.
private fun withoutEnd(
    bytes: ByteArray,
    charset: Int,
): ByteArray {
    val length =
        if (!isTwoByte(charset)) {
            bytes.indexOf(0).takeIf { it >= 0 } ?: bytes.size
        } else if (bytes.size % 2 == 1 && bytes.last() == 0.toByte()) {
            bytes.size - 1
        } else if (bytes.size > 1 && bytes.last() == 0.toByte() && bytes[bytes.size - 2] == 0.toByte()) {
            bytes.size - 2
        } else {
            bytes.size
        }
    return bytes.copyOf(length)
}
