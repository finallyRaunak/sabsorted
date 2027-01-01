package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.backup.file.ReadEnd
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharsetDecoder
import java.nio.charset.CoderResult

/**
 * Behaves as the decoder on a phone: a wrong byte is used up by the call that reports it, and half a character
 * at the end is held inside and reported only when the decoder is flushed.
 */
private class PhoneDecoder : CharsetDecoder(Charsets.UTF_8, 1f, 1f) {
    private val real = Charsets.UTF_8.newDecoder()
    private var held = false

    override fun decodeLoop(
        input: ByteBuffer,
        out: CharBuffer,
    ): CoderResult {
        val result = real.decode(input, out, false)
        if (result.isError) input.position(input.position() + result.length())
        if (result.isUnderflow && input.hasRemaining()) {
            held = true
            input.position(input.limit())
        }
        return result
    }

    override fun implFlush(out: CharBuffer): CoderResult =
        if (held) CoderResult.malformedForLength(1) else CoderResult.UNDERFLOW
}

class XmlBadByteTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun read(bytes: ByteArray) =
        XmlSource({ bytes.inputStream() }, folder.root, decoder = { PhoneDecoder() }).readAll()

    @Test
    fun aWrongByteThatTheDecoderUsedUpIsStillDamage() {
        val bytes = smses(sms("one"), sms("two"), sms("three")).toByteArray()
        bytes[String(bytes, Charsets.ISO_8859_1).indexOf("two") + 1] = 0xFF.toByte()
        val got = read(bytes)
        assertEquals(1, (got.end as ReadEnd.Damaged).afterMessages)
        assertEquals(listOf("one"), got.sms.map { it.body })
    }

    @Test
    fun halfACharacterAfterTheEndIsDamage() {
        val got = read(smses(sms("one")).toByteArray() + 0xE0.toByte())
        assertEquals(1, (got.end as ReadEnd.Damaged).afterMessages)
    }
}
