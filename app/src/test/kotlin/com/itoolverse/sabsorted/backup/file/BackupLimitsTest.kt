package com.itoolverse.sabsorted.backup.file

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.InputStream

class BackupLimitsTest {
    private fun problem(
        bytes: ByteArray,
        unlock: Unlock = Unlock.Passphrase(PASSPHRASE.toCharArray()),
    ): FileProblem = assertThrows(BackupFileException::class.java) { read(bytes, unlock) }.problem

    @Suppress("LongParameterList")
    private fun header(
        kdf: Int = 1,
        kdfVersion: Int = 0x13,
        memory: Int = 32,
        iterations: Int = 1,
        lanes: Int = 4,
        salt: Int = 16,
        cipher: Int = 1,
        compression: Int = 1,
        hint: ByteArray = ByteArray(0),
        version: Int = 1,
        extraLength: Int = 0,
    ): ByteArray {
        val fields = ByteArrayOutputStream()
        DataOutputStream(fields).apply {
            writeByte(kdf)
            writeByte(kdfVersion)
            writeInt(memory)
            writeInt(iterations)
            writeByte(lanes)
            writeByte(salt)
            write(ByteArray(salt))
            writeByte(cipher)
            writeByte(compression)
            writeLong(CREATED)
            writeByte(1)
            write(1)
            writeShort(hint.size)
            write(hint)
            write(ByteArray(32))
        }
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            write("SSBAK".toByteArray())
            writeShort(version)
            writeInt(11 + fields.size() + extraLength)
            fields.writeTo(this)
            write(ByteArray(100))
        }
        return out.toByteArray()
    }

    /** Refused from the header alone: the keys are never asked for. */
    private fun refusedBeforeDeriving(bytes: ByteArray): FileProblem {
        val never =
            object : KeyMaker {
                override val canDerive = true

                override fun derive(
                    passphrase: CharArray,
                    salt: ByteArray,
                    settings: Argon2Settings,
                ): BackupKey = throw AssertionError("derived")
            }
        val reader = BackupReader(never)
        return assertThrows(BackupFileException::class.java) {
            kotlinx.coroutines.runBlocking {
                reader.read({ ByteArrayInputStream(bytes) }, Unlock.Passphrase(PASSPHRASE.toCharArray())) {}
            }
        }.problem
    }

    @Test
    fun `header limits`() {
        for (bytes in listOf(
            header(memory = 131_073),
            header(memory = -1),
            header(iterations = 11),
            header(lanes = 9),
        )) {
            assertEquals(FileProblem.OVER_LIMIT, refusedBeforeDeriving(bytes))
        }
        assertEquals(FileProblem.OVER_LIMIT, refusedBeforeDeriving(header(hint = ByteArray(401) { 'a'.code.toByte() })))
        val bad =
            listOf(
                header(kdf = 2),
                header(kdfVersion = 0x10),
                header(iterations = 0),
                header(lanes = 0),
                header(memory = 31),
                header(salt = 15),
                header(salt = 33),
                header(cipher = 2),
                header(compression = 0),
                header(hint = byteArrayOf(0xC3.toByte())),
                header(extraLength = 1),
                header(extraLength = -1),
                header(extraLength = 4096),
                header(version = 0),
                header(kdf = 0),
                header(kdf = 0, kdfVersion = 0, memory = 0, iterations = 0, lanes = 0, salt = 16),
                header(
                    kdf = 0,
                    kdfVersion = 0,
                    memory = 0,
                    iterations = 0,
                    lanes = 0,
                    salt = 32,
                    hint = byteArrayOf(65),
                ),
                header(kdf = 0, kdfVersion = 0, memory = 1, iterations = 0, lanes = 0, salt = 32),
            )
        bad.forEachIndexed {
            index,
            bytes,
            ->
            assertEquals("case $index", FileProblem.BAD_HEADER, refusedBeforeDeriving(bytes))
        }
    }

    @Test
    fun `not a backup, and a newer one`() {
        for (bytes in listOf(
            ByteArray(0),
            "SSBA".toByteArray(),
            "<?xml version='1.0'?>".toByteArray(),
            ByteArray(5_000),
        )) {
            assertEquals(FileProblem.NOT_A_BACKUP, problem(bytes))
        }
        assertEquals(FileProblem.NEWER_VERSION, problem(header(version = 2)))
    }

    @Test
    fun `a wrong passphrase, and none`() {
        val bytes = file(protections()[1])

        assertEquals(
            FileProblem.WRONG_PASSPHRASE_OR_DAMAGED,
            problem(bytes, Unlock.Passphrase("not it at all".toCharArray())),
        )
        assertEquals(FileProblem.WRONG_PASSPHRASE_OR_DAMAGED, problem(bytes, Unlock.None))
        assertEquals(
            FileProblem.WRONG_PASSPHRASE_OR_DAMAGED,
            problem(bytes, Unlock.Key(quickKey("another passphrase"))),
        )
        assertTrue(read(bytes, Unlock.Key(quickKey())).end is ReadEnd.Complete)
    }

    @Test
    fun `a phone with too little memory derives nothing`() {
        var reader = BackupReader(Argon2KeyMaker { 16L * 1024 * 1024 })
        val bytes = file(protections()[1])
        val refused =
            assertThrows(BackupFileException::class.java) {
                kotlinx.coroutines.runBlocking {
                    reader.read({ bytes.inputStream() }, Unlock.Passphrase(PASSPHRASE.toCharArray())) {}
                }
            }
        assertEquals(FileProblem.TOO_LITTLE_MEMORY, refused.problem)
        // Without a passphrase nothing is derived.
        reader = BackupReader(Argon2KeyMaker { 1L })
        val open = file()
        kotlinx.coroutines.runBlocking { reader.read({ open.inputStream() }, Unlock.None) {} }
    }

    @Test
    fun `a record or a chunk over its limit is refused before it is read`() {
        val mms =
            raw(3, """{"n":1,"date":1,"box":"inbox","read":true,"parts":[{"index":0,"type":"a/b","size":70000}]}""")
        val over =
            listOf(
                raw(2, ByteArray(0), length = 4_194_305),
                raw(2, ByteArray(0), length = -1),
                raw(99, ByteArray(0), length = 4_194_305),
                mms + raw(4, ByteArray(0), length = 65_547),
                raw(
                    3,
                    """{"n":1,"date":1,"box":"inbox","read":true,"parts":[{"index":0,"type":"a/b","size":33554433}]}""",
                ),
                raw(
                    3,
                    """{"n":1,"date":1,"box":"inbox","read":true,"parts":[""" +
                        List(101) { """{"index":$it,"type":"a/b","text":"x"}""" }.joinToString(",") + "]}",
                ),
            )
        for (body in over) {
            assertEquals(FileProblem.OVER_LIMIT, problem(forged(body)))
        }
    }

    @Test
    fun `more records than the limit`() {
        val bytes = file()
        val refused =
            assertThrows(BackupFileException::class.java) { read(bytes, limits = FormatLimits(maxRecords = 5)) }

        assertEquals(FileProblem.OVER_LIMIT, refused.problem)
    }

    @Test(timeout = 5_000)
    fun `a small file that unpacks to a great deal is not held in memory`() {
        // 2 GiB of zeros after the end, as gzip members would give them: it stops at the first byte.
        val zeros = ByteArray(8 * 1024 * 1024)
        val end = raw(11, """{"messages":0,"counts":{"1":1}}""")
        val bomb = sealed(gzip(raw(1, MANIFEST) + end + zeros))

        assertTrue(read(bomb).end is ReadEnd.Damaged)
        assertEquals(
            FileProblem.OVER_LIMIT,
            problem(
                sealed(
                    gzip(raw(1, MANIFEST) + raw(2, zeros.copyOf(16), Int.MAX_VALUE)),
                ),
            ),
        )
    }

    /** Gives one of [pieces] at most in one read, as a stream whose next segment is not yet read does. */
    private class InPieces(
        vararg pieces: ByteArray,
    ) : InputStream() {
        private val left = pieces.map { it.inputStream() }

        private fun next() = left.firstOrNull { it.available() > 0 }

        override fun read(): Int = next()?.read() ?: -1

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = next()?.read(b, off, len) ?: -1
    }

    @Test
    fun `the member is read to the end of the stream under it`() {
        val member = gzip("made up".toByteArray())
        assertEquals("made up", OneMemberGzip(InPieces(member)).readBytes().decodeToString())

        val more = OneMemberGzip(InPieces(member, ByteArray(1)))
        assertThrows(Broken::class.java) { more.readBytes() }
    }

    @Test
    fun `the limit on records is that of the data model`() {
        assertEquals(5_000_000, FormatLimits().maxRecords)
    }

    @Test
    fun `message numbers start at 1 and only rise`() {
        fun sms(n: Int) = raw(2, """{"n":$n,"date":1,"box":"inbox","read":true}""")

        fun mms(n: Int) = raw(3, """{"n":$n,"date":1,"box":"inbox","read":true}""")
        assertTrue(read(forged(sms(1) + mms(5) + sms(6))).end is ReadEnd.Complete)
        val broken =
            listOf(sms(0), sms(-5), mms(0), sms(1) + sms(1), sms(1) + mms(1), mms(2) + sms(1), sms(2) + mms(1))
        broken.forEachIndexed { index, body -> assertTrue("case $index", read(forged(body)).end is ReadEnd.Damaged) }
    }

    @Test
    fun `only one gzip member, with no optional fields, and nothing after it`() {
        val plain = raw(1, MANIFEST) + raw(11, """{"messages":0,"counts":{"1":1}}""")
        val member = gzip(plain)
        assertTrue(read(sealed(member)).end is ReadEnd.Complete)

        val named =
            member.copyOf(10).also { it[3] = 8 } + byteArrayOf('n'.code.toByte(), 0) +
                member.copyOfRange(10, member.size)
        val wrongSum = member.copyOf().also { it[it.size - 8] = (it[it.size - 8] + 1).toByte() }
        val wrongSize = member.copyOf().also { it[it.size - 4] = (it[it.size - 4] + 1).toByte() }
        // A flag that adds no field, so that nothing but the flag is wrong.
        val flagged = member.copyOf().also { it[3] = 1 }
        val cases =
            listOf(
                member + gzip(ByteArray(0)),
                member + byteArrayOf(0),
                member + ByteArray(3_000_000),
                named,
                flagged,
                wrongSum,
                wrongSize,
                plain,
            )
        cases.forEachIndexed { index, bytes -> assertTrue("case $index", read(sealed(bytes)).end is ReadEnd.Damaged) }
    }

    @Test
    fun `unknown fields and record types are passed over, the types counted`() {
        val deep = "[".repeat(100_000) + "]".repeat(100_000)
        val sms = raw(2, """{"n":1,"date":1,"box":"inbox","read":true,"mood":{"a":[1,2]},"deep":$deep}""")
        val body = sms + raw(99, "anything at all")
        val reading = read(forged(body))
        val end = reading.end as ReadEnd.Complete

        assertEquals(mapOf(SkipReason.UNKNOWN_RECORD to 1), end.skipped)
        assertEquals(1, end.messages)
        assertEquals("", (reading.records[1] as BackupRecord.Sms).body)
        assertEquals(3, reading.records.size)
    }

    @Test
    fun `records that break the rules of a file`() {
        val sms = raw(2, """{"n":1,"date":1,"box":"inbox","read":true}""")
        val mms =
            raw(
                3,
                """{"n":2,"date":1,"box":"inbox","read":true,"parts":[{"index":0,"type":"a/b","size":2},{"index":1,"type":"a/b","size":1},{"index":2,"type":"a/b","text":"t"},{"index":3,"type":"a/b","size":1,"left_out":true}]}""",
            )

        fun chunk(
            n: Int,
            part: Int,
            number: Int,
            size: Int,
        ): ByteArray {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).apply {
                writeInt(n)
                writeShort(part)
                writeInt(number)
                write(ByteArray(size))
            }
            return raw(4, out.toByteArray())
        }
        val later = raw(2, """{"n":3,"date":1,"box":"inbox","read":true}""")
        val good = mms + chunk(2, 0, 0, 1) + chunk(2, 0, 1, 1) + chunk(2, 1, 0, 1)
        assertTrue(read(forged(sms + good)).end is ReadEnd.Complete)
        // The END made for these is right, so each is refused for its own fault.

        val broken =
            mapOf(
                "a part short" to mms + chunk(2, 0, 0, 2),
                "too long" to mms + chunk(2, 0, 0, 3),
                "number from 1" to mms + chunk(2, 0, 1, 2),
                "number twice" to mms + chunk(2, 0, 0, 1) + chunk(2, 0, 0, 1),
                "parts out of order" to mms + chunk(2, 1, 0, 1) + chunk(2, 0, 0, 2),
                "another message" to mms + chunk(3, 0, 0, 2),
                // The first part is whole, so only the size of the last one is wrong.
                "the last part too long" to mms + chunk(2, 0, 0, 2) + chunk(2, 1, 0, 2),
                "a part with text" to good + chunk(2, 2, 0, 1),
                "a part left out" to good + chunk(2, 3, 0, 1),
                "no such part" to good + chunk(2, 4, 0, 1),
                "empty chunk" to mms + chunk(2, 0, 0, 0),
                "cut short" to mms + chunk(2, 0, 0, 1) + later,
                "chunk after another record" to good + later + chunk(2, 1, 0, 1),
                "chunk with no message" to chunk(2, 0, 0, 1),
                "chunk shorter than its numbers" to mms + raw(4, ByteArray(6)),
                "the same part twice" to
                    raw(
                        3,
                        """{"n":2,"date":1,"box":"inbox","read":true,"parts":[{"index":0,"type":"a/b","size":1},{"index":0,"type":"a/b","size":1}]}""",
                    ),
                "not JSON" to raw(2, "{"),
                "not UTF-8" to raw(2, byteArrayOf(0x7b, 0xc3.toByte(), 0x7d)),
                "a field missing" to raw(2, """{"n":1,"box":"inbox","read":true}"""),
                "a wrong type" to raw(2, """{"n":1,"date":"today","box":"inbox","read":true}"""),
                "two manifests" to raw(1, MANIFEST),
            )
        for ((what, body) in broken) {
            assertTrue(what, read(forged(body)).end is ReadEnd.Damaged)
        }
    }

    @Test
    fun `END must be there, say what was read, and be last`() {
        val manifest = raw(1, MANIFEST)
        val sms = raw(2, """{"n":1,"date":1,"box":"inbox","read":true}""")
        val end = raw(11, """{"messages":1,"counts":{"1":1,"2":1}}""")
        assertTrue(read(sealed(gzip(manifest + sms + end))).end is ReadEnd.Complete)

        val broken =
            listOf(
                manifest + sms,
                sms + end,
                manifest + sms + raw(11, """{"messages":2,"counts":{"1":1,"2":1}}"""),
                manifest + sms + raw(11, """{"messages":1,"counts":{"1":1}}"""),
                manifest + sms + raw(11, """{"messages":1,"counts":{"1":1,"2":1,"5":1}}"""),
                manifest + sms + end + sms,
                manifest + sms + end + byteArrayOf(0),
                ByteArray(0),
            )
        broken.forEachIndexed { index, plain ->
            val reading = read(sealed(gzip(plain)))
            assertTrue("case $index", reading.end is ReadEnd.Damaged)
            // END is handed on only from a file that is whole.
            assertTrue("case $index", reading.records.none { it is BackupRecord.End })
        }
    }
}
