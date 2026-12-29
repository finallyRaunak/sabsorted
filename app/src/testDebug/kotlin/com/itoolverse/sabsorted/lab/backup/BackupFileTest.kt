// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPOutputStream
import kotlin.random.Random

private val SMALL = Argon2Settings(memoryKib = 64, iterations = 1, lanes = 1)
private const val PASSPHRASE = "made up passphrase"
private const val MIB = 1_048_576

// Offsets in the header, from the table of the data model.
private const val VERSION_AT = 6
private const val LENGTH_AT = 7
private const val MEMORY_AT = 13
private const val ITERATIONS_AT = 17
private const val LANES_AT = 21
private const val SALT_LENGTH_AT = 22
private const val TINK_HEADER = 40

class BackupFileTest {
    private val key = BackupKey.create(PASSPHRASE, SMALL)

    private fun file(
        attachment: Int = 0,
        backupKey: BackupKey = key,
    ): Pair<ByteArray, BackupSummary> {
        val out = ByteArrayOutputStream()
        val summary =
            BackupWriter(out, backupKey, createdAt = 1000, appVersion = "0.1.0").use { writer ->
                writer.record(RecordType.SMS, mapOf("n" to 1, "body" to "नमस्ते \"quoted\"\nline", "read" to true))
                val part = mapOf("index" to 0, "size" to attachment)
                writer.record(RecordType.MMS, mapOf("n" to 2, "parts" to listOf(part)))
                writer.attachment(2, 0, ByteArrayInputStream(Random(1).nextBytes(attachment)))
                writer.finish()
            }
        return out.toByteArray() to summary
    }

    private fun failureOf(
        bytes: ByteArray,
        keyFor: (BackupHeader) -> ByteArray = BackupReader.passphrase(PASSPHRASE),
    ): BackupFailure? =
        try {
            BackupReader.read(ByteArrayInputStream(bytes), keyFor)
            null
        } catch (failed: BackupException) {
            failed.failure
        }

    private fun headerLength(bytes: ByteArray) = BackupHeader.read(ByteArrayInputStream(bytes)).second.size

    @Test
    fun `round trip gives every record back`() {
        val (bytes, written) = file(attachment = 100_000)
        val records = mutableListOf<Pair<Int, ByteArray>>()

        val read =
            BackupReader.read(ByteArrayInputStream(bytes), BackupReader.passphrase(PASSPHRASE)) { type, payload ->
                records += type to payload
            }

        assertEquals(written, read)
        assertEquals(2, read.messages)
        // Manifest, SMS, MMS, two chunks of 64 KiB at most, END.
        assertEquals(listOf(1, 2, 3, 4, 4, 11), records.map { it.first })
        val sms = parseJson(records[1].second)
        assertEquals("नमस्ते \"quoted\"\nline", sms["body"])
        assertEquals(true, sms["read"])
        assertEquals(1L, sms["n"])
        val joined = records.filter { it.first == 4 }.flatMap { it.second.drop(10) }.toByteArray()
        assertArrayEquals(Random(1).nextBytes(100_000), joined)
        assertEquals(mapOf("1" to 1L, "2" to 1L, "3" to 1L, "4" to 2L), parseJson(records.last().second)["counts"])
    }

    @Test
    fun `header starts as the data model says`() {
        val bytes = file().first

        assertEquals("SSBAK", bytes.copyOf(5).decodeToString())
        assertEquals(listOf<Byte>(0, 1), bytes.slice(5..6))
        assertEquals(listOf<Byte>(1, 0x13, 0, 0, 0, 64, 0, 0, 0, 1, 1, 16), bytes.slice(11..22))
        assertEquals(listOf<Byte>(1, 1), bytes.slice(39..40))
        // magic to salt 39, cipher and compression 2, created_at 8, version text 1+5, key_check 32.
        assertEquals(87, headerLength(bytes))
        assertEquals(TINK_HEADER.toByte(), bytes[87])
    }

    @Test
    fun `wrong passphrase is told apart from damage`() {
        val bytes = file().first
        assertEquals(BackupFailure.WRONG_PASSPHRASE, failureOf(bytes, BackupReader.passphrase("another one")))

        bytes[bytes.size - 1] = (bytes.last().toInt() xor 1).toByte()
        assertEquals(BackupFailure.DAMAGED, failureOf(bytes))
    }

    @Test
    fun `any changed header byte fails`() {
        val bytes = file().first
        for (at in 0 until headerLength(bytes)) {
            val changed = bytes.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            assertNotEquals("byte $at", null, failureOf(changed))
        }
    }

    @Test
    fun `a file cut at any segment edge fails`() {
        val bytes = file(attachment = 2 * MIB + MIB / 2).first
        val start = headerLength(bytes)
        // Segments of 1 MiB; the first one also holds Tink's own header.
        val edges = listOf(start, start + TINK_HEADER) + (1..2).map { start + it * MIB }
        assertEquals(3, (bytes.size - start + MIB - 1) / MIB)

        for (edge in edges) {
            for (cut in listOf(edge - 1, edge, edge + 1)) {
                assertNotEquals("cut at $cut", null, failureOf(bytes.copyOf(cut)))
            }
        }
        assertEquals(BackupFailure.DAMAGED, failureOf(bytes.copyOf(bytes.size - 1)))
        assertEquals(BackupFailure.DAMAGED, failureOf(bytes + 0))
    }

    @Test
    fun `costly or broken settings are refused before anything is derived`() {
        val bytes = file().first
        var derived = 0
        val counting = { _: BackupHeader -> derived++.let { key.bytes } }

        fun with(
            at: Int,
            vararg values: Int,
        ) = bytes.copyOf().also { copy -> values.forEachIndexed { i, v -> copy[at + i] = v.toByte() } }

        // 129 MiB, 11 passes, 9 lanes, a huge header, a 15 and a 33 byte salt.
        assertEquals(BackupFailure.OVER_LIMIT, failureOf(with(MEMORY_AT, 0, 2, 4, 0), counting))
        assertEquals(BackupFailure.OVER_LIMIT, failureOf(with(MEMORY_AT, 255, 255, 255, 255), counting))
        assertEquals(BackupFailure.OVER_LIMIT, failureOf(with(ITERATIONS_AT, 0, 0, 0, 11), counting))
        assertEquals(BackupFailure.OVER_LIMIT, failureOf(with(LANES_AT, 9), counting))
        assertEquals(BackupFailure.BAD_HEADER, failureOf(with(LENGTH_AT, 255, 255, 255, 255), counting))
        assertEquals(BackupFailure.BAD_HEADER, failureOf(with(LENGTH_AT, 0, 0, 0, 88), counting))
        assertEquals(BackupFailure.BAD_HEADER, failureOf(with(SALT_LENGTH_AT, 15), counting))
        assertEquals(BackupFailure.BAD_HEADER, failureOf(with(SALT_LENGTH_AT, 33), counting))
        assertEquals(BackupFailure.NEWER_VERSION, failureOf(with(VERSION_AT, 2), counting))
        assertEquals(BackupFailure.NOT_A_BACKUP, failureOf(with(0, 'X'.code), counting))
        assertEquals(0, derived)
    }

    /** A file with the right key and any plain content, as a broken or hostile writer could make. */
    private fun sealed(
        records: List<Pair<Int, ByteArray>>,
        after: ByteArray = ByteArray(0),
        declared: Int? = null,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val header = BackupHeader(SMALL, key.salt, 1000, "0.1.0", BackupKey.keyCheck(key.bytes)).encode()
        out.write(header)
        backupCipher(key.bytes).newEncryptingStream(out, header).use { encrypted ->
            val plain = ByteArrayOutputStream()
            GZIPOutputStream(plain).use { gzip ->
                val data = DataOutputStream(gzip)
                for ((type, payload) in records) {
                    data.writeInt(declared ?: payload.size)
                    data.writeByte(type)
                    data.write(payload)
                }
            }
            encrypted.write(plain.toByteArray() + after)
        }
        return out.toByteArray()
    }

    private fun end(counts: String) = 11 to """{"messages":0,"counts":{$counts}}""".toByteArray()

    private val manifest = 1 to "{}".toByteArray()

    @Test
    fun `a file without a right END, or with something after it, is damaged`() {
        val good = listOf(manifest, end("\"1\":1"))

        assertEquals(null, failureOf(sealed(good)))
        assertEquals(BackupFailure.DAMAGED, failureOf(sealed(listOf(manifest))))
        assertEquals(BackupFailure.DAMAGED, failureOf(sealed(listOf(manifest, end("\"1\":2")))))
        assertEquals(BackupFailure.DAMAGED, failureOf(sealed(good + manifest)))
        assertEquals(BackupFailure.DAMAGED, failureOf(sealed(good, after = byteArrayOf(1, 2, 3))))
        assertEquals(BackupFailure.DAMAGED, failureOf(sealed(good, after = ByteArray(100_000))))
    }

    @Test
    fun `segments after the end of the gzip data are still checked`() {
        // Three segments that no record needs. A reader that stops with the gzip data never sees them.
        val long = sealed(listOf(manifest, end("\"1\":1")), after = ByteArray(3 * MIB))
        val flipped = long.copyOf().also { it[it.size - 1] = (it.last() + 1).toByte() }

        for (bytes in listOf(long, long.copyOf(long.size - 2 * MIB), flipped)) {
            assertEquals(BackupFailure.DAMAGED, failureOf(bytes))
        }
    }

    @Test
    fun `record lengths are limited and unknown types are counted`() {
        assertEquals(null, failureOf(sealed(listOf(manifest, 42 to ByteArray(5), end("\"1\":1,\"42\":1")))))
        assertEquals(BackupFailure.OVER_LIMIT, failureOf(sealed(listOf(manifest), declared = Int.MAX_VALUE)))
        assertEquals(BackupFailure.OVER_LIMIT, failureOf(sealed(listOf(manifest), declared = -1)))
        val deep = 2 to ("{\"a\":" + "[".repeat(100_000)).toByteArray()
        assertEquals(BackupFailure.DAMAGED, failureOf(sealed(listOf(manifest, deep))))
    }

    private fun chunk(
        n: Int,
        part: Int,
        bytes: Int = 1,
    ) = 4 to byteArrayOf(0, 0, 0, n.toByte(), 0, part.toByte(), 0, 0, 0, 0) + ByteArray(bytes)

    /** Message 2 with a part for each size; a null size states none. */
    private fun mms(vararg sizes: Int?): Pair<Int, ByteArray> {
        val parts =
            sizes.withIndex().joinToString(",") { (index, size) ->
                if (size == null) """{"index":$index}""" else """{"index":$index,"size":$size}"""
            }
        return 3 to """{"n":2,"parts":[$parts]}""".toByteArray()
    }

    /** A sealed file of the manifest, [records] and a matching END. */
    private fun failureWith(vararg records: Pair<Int, ByteArray>): BackupFailure? {
        val all = listOf(manifest, *records)
        val counts = all.groupingBy { it.first }.eachCount().entries
        val messages = records.count { it.first == 2 || it.first == 3 }
        val stated = counts.joinToString(",") { "\"${it.key}\":${it.value}" }
        return failureOf(sealed(all + (11 to """{"messages":$messages,"counts":{$stated}}""".toByteArray())))
    }

    @Test
    fun `chunks only follow their message, part after part`() {
        assertEquals(null, failureWith(mms(1, 1), chunk(2, 0), chunk(2, 1)))
        assertEquals(BackupFailure.DAMAGED, failureWith(chunk(2, 0)))
        assertEquals(BackupFailure.DAMAGED, failureWith(mms(1), chunk(3, 0)))
        assertEquals(BackupFailure.DAMAGED, failureWith(mms(1, 1), chunk(2, 1), chunk(2, 0)))
    }

    @Test
    fun `the chunks of a part add up to its stated size`() {
        assertEquals(null, failureWith(mms(null, 5), chunk(2, 1, bytes = 5)))
        assertEquals(null, failureWith(mms(0)))
        assertEquals(BackupFailure.DAMAGED, failureWith(mms(5), chunk(2, 0, bytes = 4)))
        assertEquals(BackupFailure.DAMAGED, failureWith(mms(5), chunk(2, 0, bytes = 6)))
        // No chunk at all, for the last message and for one with another after it.
        assertEquals(BackupFailure.DAMAGED, failureWith(mms(5)))
        assertEquals(BackupFailure.DAMAGED, failureWith(mms(5), mms(0)))
        // A chunk for a part that states no size.
        assertEquals(BackupFailure.DAMAGED, failureWith(mms(null), chunk(2, 0)))
    }

    @Test
    fun `a failed read of the storage is not a damaged file`() {
        val bytes = file(attachment = 100_000).first
        for (failAt in listOf(3, headerLength(bytes) + 10, bytes.size - 10)) {
            val source = ByteArrayInputStream(bytes)
            var read = 0
            val failing =
                object : InputStream() {
                    override fun read(): Int = throw IOException("not used")

                    override fun read(
                        buffer: ByteArray,
                        offset: Int,
                        length: Int,
                    ): Int {
                        if (read >= failAt) throw IOException("made up")
                        return source.read(buffer, offset, minOf(length, failAt - read)).also { read += it }
                    }
                }

            val thrown =
                assertThrows(IOException::class.java) {
                    BackupReader.read(failing, BackupReader.passphrase(PASSPHRASE))
                }
            assertEquals("at $failAt", IOException::class.java, thrown.javaClass)
        }
    }

    @Test
    fun `one Hindi passphrase in two Unicode forms gives one key`() {
        // The letter qa as one code point, and as ka with a dot below; nnna the other way round.
        val one = "\u0958\u093F\u0932\u093E \u0929 1234"
        val two = "\u0915\u093C\u093F\u0932\u093E \u0928\u093C 1234"
        assertNotEquals(one, two)

        assertArrayEquals(BackupKey.derive(one, key.salt, SMALL), BackupKey.derive(two, key.salt, SMALL))
    }

    @Test
    fun `the settings of the data model work`() {
        val real = BackupKey.create(PASSPHRASE)
        assertEquals(Argon2Settings(65_536, 3, 4), real.settings)
        assertEquals(16, real.salt.size)
        assertEquals(32, real.bytes.size)

        // Derives once more, from what the header holds.
        assertEquals(null, failureOf(file(backupKey = real).first))
    }

    @Test
    fun `nothing printed shows the key or the content`() {
        assertEquals("BackupKey(hidden)", key.toString())
    }
}
