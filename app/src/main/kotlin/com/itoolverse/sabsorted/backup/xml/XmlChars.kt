package com.itoolverse.sabsorted.backup.xml

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction

private const val BUFFER = 16 * 1024
internal const val END = -1
private val SPACES = charArrayOf(' ', '\t', '\n', '\r')

internal fun isSpace(char: Int) = char != END && char.toChar() in SPACES

/** Characters of the file with line ends made one kind, and a count against the size of one element. */
internal class XmlChars(
    input: InputStream,
    private val check: () -> Unit,
    decoder: CharsetDecoder,
) {
    private val text = Utf8Text(input, decoder)
    private val buffer = CharArray(BUFFER)
    private var length = 0
    private var at = 0
    private var position = 0L
    private var end = Long.MAX_VALUE
    private var ahead: Int? = null
    private var afterReturn = false

    fun limit(chars: Int) {
        end = position + chars
    }

    fun unlimited() {
        end = Long.MAX_VALUE
    }

    /**
     * Runs [work] without counting what it reads against the size of the element, and says whether the element
     * would have been too large with it. Only for what is not kept in memory.
     */
    fun uncounted(work: () -> Unit): Boolean {
        val left = end - position
        val start = position
        unlimited()
        work()
        val over = position - start > left
        end = position + left
        return over
    }

    fun peek(): Int = ahead ?: next().also { ahead = it }

    fun read(): Int {
        val char = peek()
        ahead = null
        return char
    }

    /** Where an end of the file is not allowed. */
    fun need(): Char {
        val char = read()
        if (char == END) throw XmlBroken()
        return char.toChar()
    }

    private fun next(): Int {
        var char = raw()
        if (afterReturn && char == '\n'.code) char = raw()
        afterReturn = char == '\r'.code
        return if (afterReturn) '\n'.code else char
    }

    private fun raw(): Int {
        if (at == length && !fill()) return END
        if (++position > end) throw XmlOverLimit()
        return buffer[at++].code
    }

    private fun fill(): Boolean {
        check()
        length = text.read(buffer)
        at = 0
        return length > 0
    }
}

/**
 * Decodes UTF-8 and stops at the first wrong byte, after giving every character before it: the decoder of the
 * standard reader drops them, and with them whole messages.
 */
private class Utf8Text(
    private val input: InputStream,
    decoder: CharsetDecoder,
) {
    private val decoder =
        decoder
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
    private val bytes = ByteBuffer.allocate(BUFFER).limit(0) as ByteBuffer
    private var over = false
    private var done = false
    private var wrong = false

    /**
     * How many characters were put into [into], 0 at the end. A wrong byte is remembered and thrown at the next
     * call: the decoder on a phone uses it up when it reports it, so it would not be met again.
     */
    fun read(into: CharArray): Int {
        val chars = CharBuffer.wrap(into)
        while (chars.position() == 0 && !done && !wrong) decode(chars)
        if (chars.position() == 0 && wrong) throw XmlBroken()
        return chars.position()
    }

    private fun decode(chars: CharBuffer) {
        var result = decoder.decode(bytes, chars, over)
        if (over && result.isUnderflow) {
            // The decoder on a phone holds half a character inside and reports it only now.
            result = decoder.flush(chars)
            done = true
        }
        wrong = result.isError
        if (chars.position() == 0 && !over) more()
    }

    private fun more() {
        bytes.compact()
        val read = input.read(bytes.array(), bytes.position(), bytes.remaining())
        if (read < 0) over = true else bytes.position(bytes.position() + read)
        bytes.flip()
    }
}
