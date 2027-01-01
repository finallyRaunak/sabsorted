package com.itoolverse.sabsorted.backup.file

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

class BackupRoundTripTest {
    @Test
    fun `every record type comes back, with and without a passphrase`() {
        for (protection in protections()) {
            val reading = read(file(protection))
            val end = reading.end as ReadEnd.Complete

            assertEquals(3, end.messages)
            assertTrue(end.skipped.isEmpty())
            assertEquals(records().map(::shape), reading.records.dropLast(1).map(::shape))
            val last = reading.records.last() as BackupRecord.End
            assertEquals(3, last.messages)
            assertEquals(
                mapOf(
                    "1" to 1,
                    "2" to 2,
                    "3" to 1,
                    "4" to 1,
                    "5" to 1,
                    "6" to 1,
                    "7" to 1,
                    "8" to 1,
                    "9" to 1,
                    "10" to 1,
                ),
                last.counts,
            )
        }
    }

    @Test
    fun `the header says what the file is`() {
        val open = BackupReader().header(ByteArrayInputStream(file()))
        val closed = BackupReader().header(ByteArrayInputStream(file(protections()[1])))

        assertFalse(open.protected)
        assertEquals(null, open.hint)
        assertEquals(CREATED, open.createdAt)
        assertEquals("1.0.0", open.appVersion)
        assertTrue(closed.protected)
        assertEquals("made up hint", closed.hint)
        assertEquals(QUICK, closed.settings)
    }

    @Test
    fun `the id is the hash of the header and the next 40 bytes, and differs in every file`() {
        val bytes = file(protections()[1])
        val headerLength = bytes.copyOfRange(7, 11).fold(0) { sum, byte -> sum * 256 + (byte.toInt() and 0xff) }
        val expected = MessageDigest.getInstance("SHA-256").digest(bytes.copyOf(headerLength + 40))

        assertArrayEquals(expected, BackupReader().header(ByteArrayInputStream(bytes)).hash)
        assertFalse(expected.contentEquals(BackupReader().header(ByteArrayInputStream(file(protections()[1]))).hash))
    }

    @Test
    fun `a file without a passphrase has a new key of 32 bytes each time, in its header`() {
        val first = BackupReader().header(ByteArrayInputStream(file()))
        val second = BackupReader().header(ByteArrayInputStream(file()))

        assertEquals(32, first.salt.size)
        assertFalse(first.salt.contentEquals(second.salt))
    }

    @Test
    fun `the writer says what it wrote`() {
        val out = ByteArrayOutputStream()
        val written =
            BackupWriter(out, Protection.None, CREATED, "1.0.0").use { writer ->
                records().forEach(writer::write)
                writer.finish()
            }

        assertEquals(3, written.messages)
        assertEquals(records().size + 1, written.records)
        assertArrayEquals(BackupReader().header(ByteArrayInputStream(out.toByteArray())).hash, written.headerHash)
    }

    @Test
    fun `finish leaves the stream open, to be flushed to disk, and close closes it`() {
        var closed = false
        val out =
            object : ByteArrayOutputStream() {
                override fun close() {
                    closed = true
                }
            }
        val writer = BackupWriter(out, Protection.None, CREATED, "1.0.0")
        records().forEach(writer::write)
        writer.finish()

        assertFalse(closed)
        assertTrue(read(out.toByteArray()).end is ReadEnd.Complete)
        writer.close()
        assertTrue(closed)
    }

    @Test
    fun `a writer closed without finish leaves no complete file`() {
        for (count in 1..records().size) {
            val out = ByteArrayOutputStream()
            BackupWriter(out, Protection.None, CREATED, "1.0.0", SMALL).use { writer ->
                records().take(count).forEach(writer::write)
            }

            assertTrue(read(out.toByteArray(), limits = SMALL).end is ReadEnd.Damaged)
        }
    }

    @Test
    fun `a part given as a stream is cut into chunks of 64 KiB`() {
        val picture = ByteArray(150_000) { (it % 251).toByte() }
        val all = records(picture)
        val out = ByteArrayOutputStream()
        BackupWriter(out, Protection.None, CREATED, "1.0.0").use { writer ->
            all.takeWhile { it !is BackupRecord.Chunk }.forEach(writer::write)
            writer.part(2, 1, picture.size.toLong(), picture.inputStream())
            all.takeLastWhile { it !is BackupRecord.Chunk }.forEach(writer::write)
            writer.finish()
        }

        val chunks = read(out.toByteArray()).records.filterIsInstance<BackupRecord.Chunk>()

        assertEquals(listOf(65_536, 65_536, 18_928), chunks.map { it.bytes.size })
        assertEquals(listOf(0, 1, 2), chunks.map { it.chunk })
        assertArrayEquals(picture, chunks.fold(ByteArray(0)) { sum, chunk -> sum + chunk.bytes })
    }

    @Test
    fun `a part whose bytes are fewer, more or unreadable stops the writing`() {
        val mms = records().take(3)
        val broken =
            object : InputStream() {
                override fun read(): Int = throw IOException("made up")
            }
        val sources =
            mapOf(
                FileProblem.DAMAGED to listOf(ByteArray(8).inputStream(), ByteArray(10).inputStream()),
                FileProblem.UNREADABLE to listOf(broken),
            )
        for ((problem, streams) in sources) {
            for (stream in streams) {
                BackupWriter(ByteArrayOutputStream(), Protection.None, CREATED, "1.0.0").use { writer ->
                    mms.forEach(writer::write)
                    val refused = assertThrows(BackupFileException::class.java) { writer.part(2, 1, 9, stream) }
                    assertEquals(problem, refused.problem)
                    assertEquals(null, refused.cause)
                }
            }
        }
    }

    @Test
    fun `the writer refuses what no reader would take`() {
        val manifest = records().first()
        val tooMany = List(101) { FilePart(it, "text/plain", text = "x") }
        val tooManyLeftOut = List(1_001) { FilePart(it, "a/b", size = 1, leftOut = true) }

        fun mms(parts: List<FilePart>) = BackupRecord.Mms(1, date = 1, box = FileBox.INBOX, read = true, parts = parts)
        val cases =
            listOf(
                BackupRecord.Sms(1, body = "x".repeat(4_194_304), date = 1, box = FileBox.INBOX, read = true),
                mms(tooMany),
                mms(tooManyLeftOut),
                mms(listOf(FilePart(0, "image/jpeg", size = 33_554_433))),
            )
        for (record in cases) {
            BackupWriter(ByteArrayOutputStream(), Protection.None, CREATED, "1.0.0").use { writer ->
                writer.write(manifest)
                val refused = assertThrows(BackupFileException::class.java) { writer.write(record) }
                assertEquals(FileProblem.OVER_LIMIT, refused.problem)
            }
        }
        val three = FormatLimits(maxRecords = 3)
        BackupWriter(ByteArrayOutputStream(), Protection.None, CREATED, "1.0.0", three).use {
            records().take(2).forEach(it::write)
            // One place is kept for END.
            it.finish()
        }
        BackupWriter(ByteArrayOutputStream(), Protection.None, CREATED, "1.0.0", three).use {
            records().take(2).forEach(it::write)
            val third = BackupRecord.Sms(2, body = "x", date = 1, box = FileBox.INBOX, read = true)
            assertThrows(BackupFileException::class.java) { it.write(third) }
        }
    }

    private fun sms(n: Int) = BackupRecord.Sms(n, body = "x", date = 1, box = FileBox.INBOX, read = true)

    @Test
    fun `the writer refuses message numbers that do not rise from 1`() {
        for (numbers in listOf(listOf(0), listOf(-1), listOf(1, 1), listOf(2, 1))) {
            BackupWriter(ByteArrayOutputStream(), Protection.None, CREATED, "1.0.0").use { writer ->
                writer.write(records().first())
                numbers.dropLast(1).forEach { writer.write(sms(it)) }
                val refused = assertThrows(BackupFileException::class.java) { writer.write(sms(numbers.last())) }
                assertEquals(FileProblem.DAMAGED, refused.problem)
            }
        }
    }

    /** Every way the writer can say no, each after a manifest. */
    private fun refusals(): Map<String, (BackupWriter) -> Unit> {
        val mms = records()[2]
        val unreadable =
            object : InputStream() {
                override fun read(): Int = throw IOException("made up")
            }
        val long = "x".repeat(4_194_304)

        fun mms(parts: List<FilePart>) = BackupRecord.Mms(9, date = 1, box = FileBox.INBOX, read = true, parts = parts)

        fun part(
            size: Int,
            bytes: InputStream,
        ): (BackupWriter) -> Unit =
            { writer ->
                writer.write(mms(listOf(FilePart(0, "a/b", size = size.toLong()))))
                writer.part(9, 0, size.toLong(), bytes)
            }
        return mapOf(
            // Refused after its parts were noted.
            "record too long" to { it.write(mms(listOf(FilePart(0, "a/b", name = long, size = 1)))) },
            "too many parts" to { it.write(mms(List(101) { index -> FilePart(index, "a/b", text = "x") })) },
            // Refused after all the stated bytes were written: the part is cut.
            "part too long" to part(65_536, ByteArray(65_537).inputStream()),
            "part too short" to part(9, ByteArray(8).inputStream()),
            "part unreadable" to part(9, unreadable),
            "bytes for a part of none" to { it.part(1, 0, 0, ByteArray(1).inputStream()) },
            "part not stated" to { it.part(1, 0, 9, ByteArray(9).inputStream()) },
            "chunk not stated" to { it.write(BackupRecord.Chunk(1, 0, 0, ByteArray(1))) },
            "number from 0" to { it.write(sms(0)) },
            "part still due" to {
                it.write(mms)
                it.write(records().last())
            },
            "finished with a part due" to {
                it.write(mms)
                it.finish()
            },
            "a second manifest" to { it.write(records().first()) },
            "END from outside" to { it.write(BackupRecord.End(0, emptyMap())) },
        )
    }

    @Test
    fun `a writer that has refused anything takes nothing more and finishes no file`() {
        for ((what, refusal) in refusals()) {
            val out = ByteArrayOutputStream()
            BackupWriter(out, Protection.None, CREATED, "1.0.0", SMALL).use { writer ->
                writer.write(records().first())
                assertTrue(what, runCatching { refusal(writer) }.isFailure)
                assertThrows(what, IllegalStateException::class.java) { writer.write(sms(100)) }
                assertThrows(what, IllegalStateException::class.java) {
                    writer.part(1, 0, 0, ByteArray(0).inputStream())
                }
                assertThrows(what, IllegalStateException::class.java) { writer.finish() }
            }
            assertTrue(what, read(out.toByteArray(), limits = SMALL).end is ReadEnd.Damaged)
        }
    }

    @Test
    fun `a writer whose storage failed finishes no file`() {
        var full = false
        val out =
            object : ByteArrayOutputStream() {
                override fun write(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ) = if (full) throw IOException("made up") else super.write(b, off, len)
            }
        val noise = java.util.Random(1)
        BackupWriter(out, Protection.None, CREATED, "1.0.0", SMALL).use { writer ->
            writer.write(records().first())
            full = true
            assertThrows(IOException::class.java) {
                for (n in 1..2_000) {
                    val body = String(CharArray(100) { 'a' + noise.nextInt(26) })
                    writer.write(BackupRecord.Sms(n, body = body, date = 1, box = FileBox.INBOX, read = true))
                }
            }
            full = false
            assertThrows(IllegalStateException::class.java) { writer.finish() }
        }
    }

    @Test
    fun `a part of no bytes must have none`() {
        BackupWriter(ByteArrayOutputStream(), Protection.None, CREATED, "1.0.0").use { writer ->
            writer.write(records().first())
            writer.part(1, 0, 0, ByteArray(0).inputStream())
            val refused =
                assertThrows(BackupFileException::class.java) { writer.part(1, 0, 0, ByteArray(1).inputStream()) }
            assertEquals(FileProblem.DAMAGED, refused.problem)
        }
    }

    @Test
    fun `a cancelled reading stops inside a run of unknown records`() =
        runBlocking {
            val noise = java.util.Random(1)
            val unknown = (1..200).fold(ByteArray(0)) { sum, _ -> sum + raw(99, ByteArray(100).also(noise::nextBytes)) }
            val bytes = sealed(gzip(raw(1, MANIFEST) + unknown), SMALL)
            var taken = 0
            var job: kotlinx.coroutines.Job? = null
            // The cancel comes while a record is being read, not between two that are handed on.
            val open = {
                object : java.io.FilterInputStream(bytes.inputStream()) {
                    override fun read(
                        b: ByteArray,
                        off: Int,
                        len: Int,
                    ): Int {
                        if (taken > 4_000) job?.cancel()
                        return super.read(b, off, len).also { taken += maxOf(it, 0) }
                    }
                }
            }
            val reading = async { BackupReader(SMALL).read(open, Unlock.None) {} }
            job = reading

            val failure = runCatching { reading.await() }.exceptionOrNull()
            assertTrue(failure is CancellationException)
            assertTrue("$taken of ${bytes.size}", taken < bytes.size / 2)
        }

    @Test
    fun `the writer refuses records out of order`() {
        fun writing(block: (BackupWriter) -> Unit) =
            BackupWriter(ByteArrayOutputStream(), Protection.None, CREATED, "1.0.0").use(block)
        val all = records()

        writing { assertThrows(IllegalStateException::class.java) { it.write(all[1]) } }
        writing { writer ->
            all.take(3).forEach(writer::write)
            // The picture has not been given yet.
            assertThrows(BackupFileException::class.java) { writer.write(all.first { it is BackupRecord.Settings }) }
        }
        writing { writer ->
            all.take(3).forEach(writer::write)
            assertThrows(BackupFileException::class.java) { writer.finish() }
        }
        writing { writer ->
            writer.write(all[0])
            assertThrows(IllegalStateException::class.java) { writer.write(BackupRecord.End(0, emptyMap())) }
        }
    }

    @Test
    fun `a text with half an emoji comes back as it was`() {
        val body = "cut \uD83D here \uDE00 and whole \uD83D\uDE00"
        val sms = BackupRecord.Sms(1, body = body, date = 1, box = FileBox.INBOX, read = true)
        val reading = read(file(records = listOf(records()[0], sms)))

        assertEquals(body, (reading.records[1] as BackupRecord.Sms).body)
    }

    @Test
    fun `what the consumer throws comes out unchanged`() {
        val bytes = file()
        for (thrown in listOf(IOException("mine"), IllegalStateException("mine"), CancellationException("mine"))) {
            val caught =
                assertThrows(thrown.javaClass) {
                    runBlocking { BackupReader().read({ bytes.inputStream() }, Unlock.None) { throw thrown } }
                }
            assertEquals("mine", caught.message)
        }
    }

    @Test
    fun `a cancelled reading stops between two records`() =
        runBlocking {
            var seen = 0
            val reading =
                async {
                    BackupReader().read({ file().inputStream() }, Unlock.None) {
                        seen++
                        coroutineContext[kotlinx.coroutines.Job]!!.cancel()
                    }
                }

            runCatching { reading.await() }
            assertTrue(reading.isCancelled)
            assertEquals(1, seen)
        }

    @Test
    fun `a source gives the records, and refuses another file under the same name`() =
        runBlocking {
            var bytes = file(protections()[1])
            val source = BackupReader().source({ bytes.inputStream() }, Unlock.Passphrase(PASSPHRASE.toCharArray()))
            val first = mutableListOf<String>()
            val second = mutableListOf<String>()

            source.each { first += shape(it) }
            source.each { second += shape(it) }
            assertEquals(first, second)
            assertArrayEquals(BackupReader().header(bytes.inputStream()).hash, source.id)

            bytes = file(protections()[1])
            var given = 0
            val refused = runCatching { source.each { given++ } }.exceptionOrNull() as BackupFileException
            assertEquals(FileProblem.UNREADABLE, refused.problem)
            assertEquals(0, given)
        }

    @Test
    fun `storage that cannot be read is not damage, and names nothing`() {
        val bytes = file()
        val opens =
            listOf<() -> InputStream>(
                { throw IOException("/made/up/path") },
                { throw SecurityException("content://made.up") },
                {
                    object : InputStream() {
                        var at = 0

                        override fun read(): Int =
                            if (at >
                                200
                            ) {
                                throw IOException("made up")
                            } else {
                                bytes[at++].toInt() and 0xff
                            }
                    }
                },
            )
        for (open in opens) {
            val refused =
                assertThrows(BackupFileException::class.java) {
                    runBlocking { BackupReader().read(open, Unlock.None) {} }
                }
            assertSame(FileProblem.UNREADABLE, refused.problem)
            assertEquals(null, refused.cause)
        }
    }

    @Test
    fun `nothing that holds a key, a hint or a text shows it`() {
        val key = quickKey()
        val protection = Protection.Passphrase(key, "made up hint")
        val unlock = Unlock.Passphrase(PASSPHRASE.toCharArray())
        val header = BackupReader().header(file(protection).inputStream())
        val shown = listOf(key, protection, unlock, Unlock.Key(key), header, records()[1], records()[2]).joinToString()

        for (secret in listOf("hint", PASSPHRASE, "[B@", "See you", "5550000")) {
            assertFalse(secret, shown.contains(secret, ignoreCase = false))
        }
    }
}
