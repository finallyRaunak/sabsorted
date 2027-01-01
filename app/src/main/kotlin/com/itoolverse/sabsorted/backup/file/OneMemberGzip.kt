package com.itoolverse.sabsorted.backup.file

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Inflater

private const val GZIP_HEADER = 10
private const val GZIP_TRAILER = 8
private const val ID1 = 0x1f
private const val ID2 = 0x8b
private const val DEFLATE = 8

/** Small, because a decrypting stream that fails loses all it was filling, good segments before the bad one too. */
private const val BUFFER = 512

/**
 * Exactly one gzip member with no optional header fields, and then the end of [input]. Java's own reader takes a
 * second member and passes over bytes it does not understand, and may stop before the last segment is proved.
 * [read] gives -1 only after [input] has given -1 right after the member.
 */
internal class OneMemberGzip(
    private val input: InputStream,
) : InputStream() {
    private val inflater = Inflater(true)
    private val sum = CRC32()
    private val buffer = ByteArray(BUFFER)
    private var buffered = 0
    private var started = false
    private var ended = false

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and UByte.MAX_VALUE.toInt()
    }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int =
        when {
            len == 0 -> 0
            ended -> -1
            else -> unpack(b, off, len)
        }

    /** At least one byte, or -1 once the member and what must follow it are proved. */
    private fun unpack(
        into: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        if (!started) readStart()
        var count = inflater.inflate(into, off, len)
        while (count == 0 && !inflater.finished()) {
            if (!inflater.needsInput()) broken()
            feed()
            count = inflater.inflate(into, off, len)
        }
        if (count > 0) {
            sum.update(into, off, count)
        } else {
            readEnd()
        }
        return if (count > 0) count else -1
    }

    override fun close() = inflater.end()

    private fun readStart() {
        val header = ByteArray(GZIP_HEADER)
        if (input.fill(header) < header.size) broken()
        val isPlain =
            header[0] == ID1.toByte() && header[1] == ID2.toByte() && header[2] == DEFLATE.toByte() &&
                header[GZIP_FLAGS] == 0.toByte()
        if (!isPlain) broken()
        started = true
    }

    private fun feed() {
        val count = input.read(buffer)
        if (count < 0) broken()
        buffered = count
        inflater.setInput(buffer, 0, count)
    }

    /** The sum and the length of the member, then nothing. */
    private fun readEnd() {
        val left = inflater.remaining
        if (left > GZIP_TRAILER) broken()
        val trailer = ByteArray(GZIP_TRAILER)
        buffer.copyInto(trailer, 0, buffered - left, buffered)
        if (input.fill(trailer, left) < GZIP_TRAILER || input.read() >= 0) broken()
        val numbers =
            java.nio.ByteBuffer
                .wrap(trailer)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        if (numbers.int != sum.value.toInt() || numbers.int != inflater.bytesWritten.toInt()) broken()
        ended = true
    }

    private companion object {
        const val GZIP_FLAGS = 3
    }
}
