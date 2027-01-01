package com.itoolverse.sabsorted.backup.file

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupDamageTest {
    private val originals = records().map(::shape)

    /** Never complete, never another exception, never a record that was not written. */
    private fun assertRefused(
        bytes: ByteArray,
        what: String,
        limits: FormatLimits = SMALL,
    ) {
        val records = mutableListOf<String>()
        val reading =
            try {
                read(bytes, limits = limits).also { reading -> records += reading.records.map(::shape) }
            } catch (refused: BackupFileException) {
                assertEquals(null, refused.cause)
                return
            } catch (other: Exception) {
                throw AssertionError("$what: ${other.javaClass.name}", other)
            }
        if (reading.end !is ReadEnd.Damaged) fail("$what: complete")
        assertTrue(what, records == originals.take(records.size))
        val end = reading.end as ReadEnd.Damaged
        assertTrue(what, end.afterMessages <= wholeMessages(records.size))
    }

    /** The messages that are whole within the first [count] records. The picture is the fourth record. */
    private fun wholeMessages(count: Int) =
        when {
            count < 2 -> 0
            count < 4 -> 1
            count < 5 -> 2
            else -> 3
        }

    @Test
    fun `a byte changed at any place`() {
        for (protection in protections()) {
            val bytes = file(protection, limits = SMALL)
            assertTrue(bytes.size > 5 * SMALL.segmentBytes)
            for (at in bytes.indices) {
                run {
                    val changed = bytes.copyOf().also { it[at] = (it[at].toInt() xor 0x81).toByte() }
                    assertRefused(changed, "byte $at")
                }
            }
        }
    }

    @Test
    fun `cut at any place`() {
        for (protection in protections()) {
            val bytes = file(protection, limits = SMALL)
            for (length in bytes.indices) assertRefused(bytes.copyOf(length), "cut to $length")
        }
    }

    @Test
    fun `with bytes after its end`() {
        val bytes = file(limits = SMALL)
        for (extra in listOf(1, 40, 128, 500)) assertRefused(bytes + ByteArray(extra), "$extra more")
    }

    @Test
    fun `a few places of a file with segments of the real size`() {
        val picture = ByteArray(2_500_000).also { java.util.Random(1).nextBytes(it) }
        val large = records(picture)
        val bytes = file(records = large)
        val shapes = large.map(::shape)
        assertTrue(bytes.size > 2 * 1_048_576)
        val header = bytes.copyOfRange(7, 11).fold(0) { sum, byte -> sum * 256 + (byte.toInt() and 0xff) }
        // Inside, at and beside the ends of segments: the first one ends at header + 1 MiB.
        val places =
            listOf(
                header + 1_048_575,
                header + 1_048_576,
                header + 1_048_577,
                header + 2_097_152,
                bytes.size - 1,
            )

        // The first segment is proved only when the file goes on past it. The picture ends in the third.
        val second = header + 1_048_576
        for (at in places) {
            val cut = bytes.copyOf(at)
            val changed = bytes.copyOf().also { it[at] = (it[at] + 1).toByte() }
            for ((damaged, firstIsGood) in listOf(cut to (at > second), changed to (at >= second))) {
                val reading = read(damaged)
                val end = reading.end as ReadEnd.Damaged
                assertTrue(reading.records.map(::shape) == shapes.take(reading.records.size))
                if (at < header + 2_097_152) assertEquals("at $at", if (firstIsGood) 1 else 0, end.afterMessages)
            }
        }
    }

    @Test
    fun `damage counts only messages with all their chunks`() {
        // Too large to pack away, so that some cut falls inside it.
        val picture = ByteArray(600).also { java.util.Random(1).nextBytes(it) }
        val bytes = file(records = records(picture), limits = SMALL)
        val counted =
            (0 until bytes.size).mapNotNull { length ->
                runCatching { read(bytes.copyOf(length), limits = SMALL) }.getOrNull()?.let {
                    (it.end as ReadEnd.Damaged).afterMessages to it.records
                }
            }

        assertTrue(counted.any { (messages, records) -> messages == 1 && records.any { it is BackupRecord.Mms } })
        for ((messages, records) in counted) {
            val whole = records.count { it is BackupRecord.Sms }
            val picture = if (records.any { it is BackupRecord.Chunk }) 1 else 0
            assertEquals(whole + picture, messages)
        }
    }
}
