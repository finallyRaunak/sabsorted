package com.itoolverse.sabsorted.backup.xml

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.ReadEnd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

// The size of one read of the file by the reader.
private const val EDGE = 16 * 1024
private const val WRONG = 0xFF

/** The phone's own UTF-8 decoder differs from the one unit tests run on, most of all at a wrong byte. */
@RunWith(AndroidJUnit4::class)
class XmlDecoderTest {
    private val scratch = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private fun sms(body: String) = "<sms date=\"5\" type=\"1\" body=\"$body\" />"

    private fun read(bytes: ByteArray): Pair<List<String>, ReadEnd> {
        val bodies = mutableListOf<String>()
        val end =
            runBlocking {
                XmlSource({ bytes.inputStream() }, scratch).each { if (it is BackupRecord.Sms) bodies += it.body }
            }
        return bodies to end
    }

    /** One good message, then one whose body has a wrong byte at [at] of the file, then one more. */
    private fun withWrongByteAt(at: Int) {
        val head = "<smses>${sms("one")}"
        val opening = sms("").substringBefore("\" />")
        val filler = at - head.length - opening.length
        val xml = head + sms("x".repeat(filler) + "?rest") + sms("three") + "</smses>"
        val bytes = xml.toByteArray()
        assertEquals('?'.code.toByte(), bytes[at])
        bytes[at] = WRONG.toByte()
        val (bodies, end) = read(bytes)
        assertEquals("at $at", listOf("one"), bodies)
        assertEquals("at $at", 1, (end as ReadEnd.Damaged).afterMessages)
    }

    @Test
    fun aWrongByteInTheMiddleIsDamage() = withWrongByteAt(200)

    @Test
    fun aWrongByteAtTheEdgeOfAReadIsDamage() {
        for (at in listOf(EDGE - 1, EDGE, EDGE + 1, 2 * EDGE - 1, 2 * EDGE)) withWrongByteAt(at)
    }

    @Test
    fun aCutInsideACharacterIsDamage() {
        val whole = "<smses>${sms("one")}${sms("नमस्ते")}</smses>"
        val inside = whole.substringBefore("न").toByteArray().size + 1
        val (bodies, end) = read(whole.toByteArray().copyOf(inside))
        assertEquals(listOf("one"), bodies)
        assertEquals(1, (end as ReadEnd.Damaged).afterMessages)
    }

    @Test
    fun halfACharacterAfterTheEndIsDamage() {
        val (_, end) = read("<smses>${sms("one")}</smses>".toByteArray() + 0xE0.toByte())
        assertEquals(1, (end as ReadEnd.Damaged).afterMessages)
    }
}
