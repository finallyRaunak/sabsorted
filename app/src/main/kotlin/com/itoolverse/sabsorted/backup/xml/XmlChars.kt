package com.itoolverse.sabsorted.backup.xml

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

private const val BUFFER = 16 * 1024
internal const val END = -1
private val SPACES = charArrayOf(' ', '\t', '\n', '\r')

internal fun isSpace(char: Int) = char != END && char.toChar() in SPACES

/** Characters of the file with line ends made one kind, and a count against the size of one element. */
internal class XmlChars(
    input: InputStream,
    private val check: () -> Unit,
) {
    private val text = Utf8Text(input)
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
) {
    private val decoder =
        Charsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
    private val bytes = ByteBuffer.allocate(BUFFER).limit(0) as ByteBuffer
    private var over = false

    /** How many characters were put into [into], 0 at the end. */
    fun read(into: CharArray): Int {
        val chars = CharBuffer.wrap(into)
        var waiting = true
        while (waiting) {
            val result = decoder.decode(bytes, chars, over)
            // Characters before a wrong byte are given first; the next call meets the byte again.
            if (chars.position() == 0 && result.isError) throw XmlBroken()
            waiting = chars.position() == 0 && !over
            if (waiting) more()
        }
        return chars.position()
    }

    private fun more() {
        bytes.compact()
        val read = input.read(bytes.array(), bytes.position(), bytes.remaining())
        if (read < 0) over = true else bytes.position(bytes.position() + read)
        bytes.flip()
    }
}
