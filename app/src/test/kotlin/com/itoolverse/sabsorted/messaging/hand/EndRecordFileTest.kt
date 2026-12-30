package com.itoolverse.sabsorted.messaging.hand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EndRecordFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun end(atMs: Long) = End(atMs, atMs / 2, "java.lang.Error", "", 1)

    private fun onlyFile(): File = folder.root.listFiles()!!.single()

    @Test
    fun endsAreReadBackInOrder() {
        EndRecordFile(folder.root).apply {
            add(end(10))
            add(End(20, 30, "java.lang.Error", "search", 2))
        }

        val ends = EndRecordFile(folder.root).ends()

        assertEquals(listOf(10L, 20L), ends.map { it.atMs })
        assertEquals("search", ends[1].step)
        assertEquals(30L, ends[1].elapsedMs)
        assertEquals(2L, ends[1].appVersion)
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
}
