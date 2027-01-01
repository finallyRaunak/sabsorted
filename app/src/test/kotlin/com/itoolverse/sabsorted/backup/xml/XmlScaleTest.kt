package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.ReadEnd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.InputStream
import java.io.SequenceInputStream

private const val MESSAGES = 100_000

class XmlScaleTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** The file is made as it is read, so the test holds none of it. */
    private fun file(): InputStream {
        val filler = "made up words ".repeat(20)
        val lines =
            sequenceOf("$HEADER<smses count=\"$MESSAGES\">") +
                generateSequence(1) { it + 1 }.take(MESSAGES).map { sms("$it $filler&#55357;&#56832;") } +
                sequenceOf("</smses>")
        val streams = lines.map { it.toByteArray().inputStream() as InputStream }.iterator()
        return SequenceInputStream(
            object : java.util.Enumeration<InputStream> {
                override fun hasMoreElements() = streams.hasNext()

                override fun nextElement() = streams.next()
            },
        )
    }

    @Test
    fun aHundredThousandMessagesInBoundedMemory() {
        var seen = 0
        var smallest = Long.MAX_VALUE
        var largest = 0L
        val end =
            runBlocking {
                XmlSource({ file() }, folder.root).each { record ->
                    if (record is BackupRecord.Sms && ++seen % 20_000 == 0) {
                        System.gc()
                        val used = Runtime.getRuntime().run { totalMemory() - freeMemory() }
                        smallest = minOf(smallest, used)
                        largest = maxOf(largest, used)
                    }
                }
            }
        assertEquals(MESSAGES, (end as ReadEnd.Complete).messages)
        // 100,000 held messages would be well over this.
        assert(largest - smallest < 20L * 1024 * 1024) { "grew by ${largest - smallest}" }
        assertEquals(
            0,
            folder.root
                .list()
                .orEmpty()
                .size,
        )
    }
}
