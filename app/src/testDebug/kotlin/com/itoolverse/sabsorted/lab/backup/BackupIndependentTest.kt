// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.security.GeneralSecurityException
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/*
 * The format checked by others than the code that writes it.
 *
 * The key below comes from the reference implementation of Argon2 (the phc-winner-argon2 command,
 * release 20190702), not from Bouncy Castle:
 *   printf '%s' 'made up passphrase' | argon2 'ssbak-known-salt' -id -t 3 -k 65536 -p 4 -l 32 -v 13 -r
 *
 * The reader below is written from the "Backup file" section of docs/data-model.md and from Tink's
 * published AES-GCM-HKDF streaming format
 * (https://developers.google.com/tink/streaming-aead/aes_gcm_hkdf_streaming). It uses javax.crypto
 * alone: no Tink, and none of this package's reader or header classes.
 */
private const val KNOWN_KEY = "a407fb487af29883822b9304af703ef44b8cce93d656d903ef25a653ecaf3264"
private const val SEGMENT = 1_048_576
private const val TAG = 16
private const val ATTACHMENT = 2_500_000

private class Opened(
    val segments: Int,
    val records: Map<Int, Int>,
    val end: String,
)

private fun hmac(
    key: ByteArray,
    data: ByteArray,
): ByteArray = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

private fun DataInputStream.take(size: Int) = ByteArray(size).also(::readFully)

/** The readable header by the table of the data model; returns its length. */
private fun checkHeader(
    file: ByteArray,
    key: ByteArray,
): Int {
    val data = DataInputStream(ByteArrayInputStream(file))
    assertEquals("SSBAK", data.take(5).decodeToString())
    assertEquals(1, data.readUnsignedShort())
    val length = data.readInt()
    assertEquals(1, data.readUnsignedByte())
    assertEquals(0x13, data.readUnsignedByte())
    assertEquals(65_536, data.readInt())
    assertEquals(3, data.readInt())
    assertEquals(4, data.readUnsignedByte())
    val saltLength = data.readUnsignedByte()
    assertEquals("ssbak-known-salt", data.take(saltLength).decodeToString())
    assertEquals(1, data.readUnsignedByte())
    assertEquals(1, data.readUnsignedByte())
    assertEquals(1000L, data.readLong())
    val versionLength = data.readUnsignedByte()
    assertEquals("0.1.0", data.take(versionLength).decodeToString())
    assertArrayEquals(hmac(key, "ssbak-key-check".toByteArray()), data.take(32))
    assertEquals(5 + 2 + 4 + 1 + 1 + 4 + 4 + 1 + 1 + saltLength + 1 + 1 + 8 + 1 + versionLength + 32, length)
    return length
}

/** Tink's stream: 1 length byte, salt, nonce prefix, then segments of the stated size. */
private fun decrypt(
    stream: ByteArray,
    key: ByteArray,
    associated: ByteArray,
): Pair<ByteArray, Int> {
    val headerLength = stream[0].toInt()
    assertEquals(1 + 32 + 7, headerLength)
    val salt = stream.copyOfRange(1, 33)
    val prefix = stream.copyOfRange(33, headerLength)
    // HKDF-SHA256 with one block of output; the associated data is its info.
    val derived = hmac(hmac(salt, key), associated + 1.toByte())
    val plain = ByteArrayOutputStream()
    var from = headerLength
    var index = 0
    // The first segment's size counts the stream header.
    var end = minOf(SEGMENT, stream.size)
    while (true) {
        val last = end == stream.size
        val nonce = prefix + byteArrayOf(0, 0, 0, index.toByte(), if (last) 1 else 0)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(derived, "AES"), GCMParameterSpec(TAG * 8, nonce))
        plain.write(cipher.doFinal(stream, from, end - from))
        index++
        if (last) return plain.toByteArray() to index
        from = end
        end = minOf(end + SEGMENT, stream.size)
    }
}

private fun open(
    file: ByteArray,
    key: ByteArray,
): Opened {
    val length = checkHeader(file, key)
    val (compressed, segments) = decrypt(file.copyOfRange(length, file.size), key, file.copyOf(length))
    val data = DataInputStream(GZIPInputStream(ByteArrayInputStream(compressed)).readBytes().inputStream())
    val records = sortedMapOf<Int, Int>()
    var end = ""
    while (data.available() > 0) {
        val size = data.readInt()
        val type = data.readUnsignedByte()
        val payload = data.take(size)
        records.merge(type, 1, Int::plus)
        if (type == 11) end = payload.decodeToString()
    }
    return Opened(segments, records, end)
}

class BackupIndependentTest {
    private val expected = KNOWN_KEY.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val salt = "ssbak-known-salt".toByteArray()

    @Test
    fun `the key is the one the reference implementation derives`() {
        assertArrayEquals(expected, BackupKey.derive("made up passphrase", salt, Argon2Settings.DEFAULT))
    }

    @Test
    fun `a reader written from the documents opens a file of the writer`() {
        val out = ByteArrayOutputStream()
        val key = BackupKey(salt, Argon2Settings.DEFAULT, expected)
        BackupWriter(out, key, createdAt = 1000, appVersion = "0.1.0").use {
            it.record(RecordType.SMS, mapOf("n" to 1, "body" to "Made-up test message."))
            val part = mapOf("index" to 0, "size" to ATTACHMENT)
            it.record(RecordType.MMS, mapOf("n" to 2, "parts" to listOf(part)))
            it.attachment(2, 0, ByteArrayInputStream(Random(1).nextBytes(ATTACHMENT)))
            it.finish()
        }
        val file = out.toByteArray()

        val opened = open(file, expected)

        assertEquals(3, opened.segments)
        // 2,500,000 bytes make 39 chunks of 64 KiB at most.
        assertEquals(mapOf(1 to 1, 2 to 1, 3 to 1, 4 to 39, 11 to 1), opened.records)
        assertEquals("""{"messages":2,"counts":{"1":1,"2":1,"3":1,"4":39}}""", opened.end)
        // A file cut at a segment edge has no segment marked last. The edges are counted from the
        // end of the header, whose length the file states after the magic and the format version.
        val header = DataInputStream(ByteArrayInputStream(file, 7, 4)).readInt()
        val edge = header + (file.size - header - 1) / SEGMENT * SEGMENT
        assertEquals(header + 2 * SEGMENT, edge)
        assertThrows(GeneralSecurityException::class.java) { open(file.copyOf(edge), expected) }
    }
}
