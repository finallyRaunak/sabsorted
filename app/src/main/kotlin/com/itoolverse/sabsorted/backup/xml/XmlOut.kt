package com.itoolverse.sabsorted.backup.xml

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64

private const val BLOCK = 3 * 16 * 1024
private const val NOTHING = "null"

// The same word with one letter as a number, so that it is read as the word and not as nothing.
private const val SPELLED_NOTHING = "&#110;ull"
private const val REPLACEMENT = '\uFFFD'
private val ESCAPES =
    mapOf(
        '&' to "&amp;",
        '<' to "&lt;",
        '>' to "&gt;",
        '"' to "&quot;",
        '\'' to "&apos;",
        '\t' to "&#9;",
        '\n' to "&#10;",
        '\r' to "&#13;",
    )

/** The file being written could not be written. */
internal class OutputFailed : RuntimeException()

/** Reads until [buffer] is full or the stream ends, and says how much it read. */
internal fun InputStream.fill(buffer: ByteArray): Int {
    var filled = 0
    while (filled < buffer.size) {
        val read = read(buffer, filled, buffer.size - filled)
        if (read < 0) break
        filled += read
    }
    return filled
}

/** Writes markup so that any text gives a well formed file. */
internal class XmlOut(
    stream: OutputStream,
) {
    private val writer = stream.bufferedWriter(Charsets.UTF_8)

    /** Set when a character that XML cannot hold was replaced. */
    var changed = false

    fun raw(text: String) =
        io {
            writer.write(text)
        }

    fun flush() = io { writer.flush() }

    /** An attribute. A null [value] is written the way other tools write it. */
    fun attribute(
        name: String,
        value: String?,
    ) {
        raw(" $name=\"")
        when (value) {
            null -> raw(NOTHING)
            NOTHING -> raw(SPELLED_NOTHING)
            else -> escaped(value)
        }
        raw("\"")
    }

    fun attribute(
        name: String,
        value: Long,
    ) = attribute(name, value.toString())

    /** An attribute with the Base64 of all of [bytes]. */
    fun data(
        name: String,
        bytes: InputStream,
    ) {
        raw(" $name=\"")
        val block = ByteArray(BLOCK)
        do {
            val filled = bytes.fill(block)
            val encoded = Base64.getEncoder().encodeToString(if (filled == BLOCK) block else block.copyOf(filled))
            raw(if (encoded == NOTHING) SPELLED_NOTHING else encoded)
        } while (filled == BLOCK)
        raw("\"")
    }

    private fun escaped(value: String) =
        io {
            var at = 0
            while (at < value.length) {
                val char = value[at]
                val low = value.getOrNull(at + 1)
                if (char.isHighSurrogate() && low?.isLowSurrogate() == true) {
                    writer.write(value, at, 2)
                    at += 2
                } else {
                    one(char)
                    at++
                }
            }
        }

    private fun one(char: Char) {
        val escape = ESCAPES[char]
        if (escape != null) {
            writer.write(escape)
        } else if (char < ' ' || char.isSurrogate() || char >= '\uFFFE') {
            changed = true
            writer.write(REPLACEMENT.code)
        } else {
            writer.write(char.code)
        }
    }

    private inline fun io(work: () -> Unit) {
        try {
            work()
        } catch (_: IOException) {
            throw OutputFailed()
        }
    }
}
