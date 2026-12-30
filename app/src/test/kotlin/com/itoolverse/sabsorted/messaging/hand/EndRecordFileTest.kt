package com.itoolverse.sabsorted.messaging.hand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.concurrent.thread

class EndRecordFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun end(atMs: Long) = End(atMs, atMs / 2, "java.lang.Error", "", 1, 4)

    private fun onlyFile(): File = folder.root.listFiles()!!.single()

    @Test
    fun endsAreReadBackInOrder() {
        EndRecordFile(folder.root).apply {
            add(end(10))
            add(End(20, 30, "java.lang.Error", "search", 2, 5))
        }

        val ends = EndRecordFile(folder.root).ends()

        assertEquals(listOf(10L, 20L), ends.map { it.atMs })
        assertEquals("search", ends[1].step)
        assertEquals(30L, ends[1].elapsedMs)
        assertEquals(2L, ends[1].appVersion)
        assertEquals(5, ends[1].bootCount)
    }

    @Test
    fun onlyTheNewestEndsAreKept() {
        val record = EndRecordFile(folder.root)

        repeat(30) { record.add(end(it.toLong())) }

        assertEquals((10L..29L).toList(), record.ends().map { it.atMs })
    }

    @Test
    fun clearingForgetsEverything() {
        val record = EndRecordFile(folder.root)
        record.add(end(10))

        record.clear()

        assertTrue(record.ends().isEmpty())
        assertFalse(record.takeNotice())
    }

    @Test
    fun aFolderThatIsNotThereYetIsMade() {
        val record = EndRecordFile(File(folder.root, "hand"))

        record.add(end(10))

        assertEquals(1, record.ends().size)
    }

    @Test
    fun aDamagedFileReadsAsEmptyAndIsReplaced() {
        val record = EndRecordFile(folder.root)
        record.add(end(10))
        onlyFile().writeText("not a record")

        assertTrue(record.ends().isEmpty())
        assertFalse(record.takeNotice())

        record.add(end(20))
        assertEquals(listOf(20L), record.ends().map { it.atMs })
    }

    @Test
    fun theFileIsMadeInAdvanceAtItsFullSize() {
        val record = EndRecordFile(folder.root)

        record.prepare()
        record.prepare()

        assertEquals(4_096L, onlyFile().length())
        assertTrue(record.ends().isEmpty())
        assertFalse(record.takeNotice())
    }

    @Test
    fun preparingAgainKeepsTheEnds() {
        val record = EndRecordFile(folder.root)
        record.add(end(10))

        record.prepare()

        assertEquals(listOf(10L), record.ends().map { it.atMs })
        assertTrue(record.takeNotice())
    }

    @Test
    fun theFileStaysItsSizeHoweverLongTheNames() {
        val record = EndRecordFile(folder.root)

        repeat(30) { record.add(End(it.toLong(), 0, "made.up." + "x".repeat(600), "", 1, 4)) }

        assertEquals(4_096L, onlyFile().length())
        assertEquals(29L, record.ends().last().atMs)
    }

    @Test
    fun anEndIsNotedWhenNoNewFileCanBeMade() {
        val record = EndRecordFile(folder.root)
        record.prepare()
        // A folder with something in it where the new file would go: it can be neither written nor removed.
        File(folder.root, "ends.next/taken").mkdirs()

        record.add(end(10))
        record.add(end(20))

        assertEquals(listOf(10L, 20L), record.ends().map { it.atMs })
        assertTrue(record.takeNotice())
        assertFalse(record.takeNotice())
        record.clear()
        assertTrue(record.ends().isEmpty())
    }

    @Test
    fun aHalfWrittenFileReadsAsItsWholeLines() {
        val record = EndRecordFile(folder.root)
        record.add(end(10))
        record.add(end(20))
        val written = onlyFile().readText().substringBefore('\u0000')

        for (length in 0..written.length) {
            onlyFile().writeText(written.take(length).padEnd(4_096, '\u0000'))

            val read = record.ends().map { it.atMs }
            assertTrue(read in listOf(emptyList(), listOf(10L), listOf(10L, 20L)))
        }
        assertEquals(listOf(10L, 20L), record.ends().map { it.atMs })
    }

    @Test
    fun twoOfThemOnOneFolderLoseNothing() {
        val records = listOf(EndRecordFile(folder.root), EndRecordFile(folder.root))

        records
            .map { record -> thread { repeat(10) { record.add(end(it.toLong())) } } }
            .forEach { it.join() }

        assertEquals(20, records.first().ends().size)
    }
}
