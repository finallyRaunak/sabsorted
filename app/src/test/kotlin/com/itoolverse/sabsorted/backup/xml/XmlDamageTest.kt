package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.ReadEnd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

class XmlDamageTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val whole =
        smses(sms("one &#55357;&#56832;"), mms(textPart("two") + dataPart(base64(bytes(100)))), sms("तीन"))

    @Test
    fun aFileCutAnywhereGivesNoHalfMessage() {
        val scratch = folder.newFolder()
        val all = whole.toByteArray()
        val full = read(whole, scratch)
        val rootEnds = whole.indexOf('>', whole.indexOf("<smses")) + 1
        for (cut in 0 until whole.trimEnd().toByteArray().size) {
            val source = XmlSource({ all.copyOf(cut).inputStream() }, scratch)
            val outcome = runCatching { source.readAll() }
            if (cut < rootEnds) {
                assertEquals("cut $cut", FileProblem.NOT_A_BACKUP.name, outcome.exceptionOrNull()?.message)
                continue
            }
            val got = outcome.getOrThrow()
            val given = got.records.filterIsInstance<BackupRecord.OfMessage>()
            assertEquals("cut $cut", given.size, (got.end as ReadEnd.Damaged).afterMessages)
            assertTrue("cut $cut", got.records.none { it is BackupRecord.End })
            assertEquals(full.sms.map { it.body }.take(got.sms.size), got.sms.map { it.body })
            got.mms.forEach {
                assertEquals("two", it.parts[0].text)
                assertArrayEquals(bytes(100), got.content(it.n, 1))
            }
            assertTrue("cut $cut", scratch.list().orEmpty().isEmpty())
        }
    }

    @Test
    fun anAttributeGivenTwiceIsDamage() {
        val data = "data=\"${base64(bytes(100))}\""
        val twice =
            listOf(
                sms("two").replace("body=", "body=\"other\" body="),
                mms(dataPart(base64(bytes(100))).replaceFirst("data=", "$data data=")),
            )
        for (broken in twice) {
            val got = read(smses(sms("one"), broken, sms("three")), folder.newFolder())

            assertEquals(1, (got.end as ReadEnd.Damaged).afterMessages)
            assertEquals(1, got.records.count { it is BackupRecord.OfMessage })
        }
    }

    @Test
    fun whatFollowsTheRootOrBreaksTheMarkupIsDamage() {
        val scratch = folder.root
        for (broken in listOf("$whole<sms/>", "${whole}x", whole.replace("</parts>", "</addrs>"))) {
            assertTrue(read(broken, scratch).end is ReadEnd.Damaged)
        }
        assertTrue(read("$whole  <!-- bye -->\n", scratch).end is ReadEnd.Complete)
    }

    @Test
    fun brokenBytesAreDamage() {
        val bytes = smses(sms("one"), sms("two")).toByteArray()
        bytes[String(bytes, Charsets.ISO_8859_1).indexOf("two")] = 0xFF.toByte()
        val got = XmlSource({ bytes.inputStream() }, folder.root).readAll()
        assertTrue(got.end is ReadEnd.Damaged)
        assertFalse(got.sms.any { it.body.startsWith("�") })
    }

    @Test
    fun theIdIsTheHashOfTheWholeContent() {
        val bytes = whole.toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        assertArrayEquals(digest, XmlSource({ bytes.inputStream() }, folder.root).id)
        val after = XmlSource({ bytes.inputStream() }, folder.root)
        after.readAll()
        assertArrayEquals(digest, after.id)
        val changed = whole.replace("one", "onf")
        assertFalse(digest.contentEquals(XmlSource({ changed.byteInputStream() }, folder.root).id))
        val damaged = "$whole<broken"
        val cut = XmlSource({ damaged.byteInputStream() }, folder.root)
        cut.readAll()
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(damaged.toByteArray()), cut.id)
    }

    @Test
    fun aFileThatChangedSinceItsIdWasTakenDoesNotReadAsComplete() {
        var content = whole
        val source = XmlSource({ content.byteInputStream() }, folder.root)
        source.id
        content = whole.replace("one", "onf")
        val records = mutableListOf<BackupRecord>()
        val thrown = assertThrows(BackupFileException::class.java) { runBlocking { source.each { records += it } } }
        assertEquals(FileProblem.DAMAGED, thrown.problem)
        assertTrue(records.none { it is BackupRecord.End })
    }

    @Test
    @Suppress("ThrowsCount") // The test is of three ways to fail.
    fun aFileThatCannotBeOpenedOrReadIsUnreadable() {
        val dying =
            object : InputStream() {
                private val start = whole.byteInputStream()
                private var left = 200

                override fun read(): Int = if (left-- > 0) start.read() else throw IOException("gone")
            }
        for (open in listOf<() -> InputStream>(
            { throw IOException("x") },
            { throw SecurityException("x") },
            { dying },
        )) {
            val source = XmlSource(open, folder.root)
            val thrown = assertThrows(BackupFileException::class.java) { source.readAll() }
            assertEquals(FileProblem.UNREADABLE, thrown.problem)
            assertEquals(null, thrown.cause)
        }
        assertThrows(BackupFileException::class.java) { XmlSource({ throw IOException("x") }, folder.root).id }
    }

    @Test
    fun theTemporaryFileIsGoneAfterAFailureOfTheTaker() {
        val scratch = folder.newFolder()
        val source = XmlSource({ whole.byteInputStream() }, scratch)
        for (failure in listOf(IOException("mine"), CancellationException("stop"))) {
            val thrown =
                assertThrows(failure.javaClass) {
                    runBlocking { source.each { if (it is BackupRecord.Chunk) throw failure } }
                }
            assertEquals(failure.message, thrown.message)
            assertTrue(scratch.list().orEmpty().isEmpty())
        }
    }

    @Test
    fun aScratchFolderThatCannotBeWrittenIsNotADamagedMessage() {
        val notAFolder = folder.newFile()
        val source = XmlSource({ whole.byteInputStream() }, notAFolder)
        val thrown = assertThrows(BackupFileException::class.java) { source.readAll() }
        assertEquals(FileProblem.UNREADABLE, thrown.problem)
    }

    @Test
    fun partsThatAreLeftOutDoNotStayOnDisk() {
        val scratch = folder.newFolder()
        val big = dataPart(base64(bytes(40_000)))
        val xml = smses(mms(big + big + big + dataPart(base64(bytes(5)))))
        var onDisk = -1L
        val source = XmlSource({ xml.byteInputStream() }, scratch, XmlLimits(attachmentBytes = 20_000))
        runBlocking {
            source.each {
                if (it is BackupRecord.Chunk) {
                    onDisk =
                        scratch.listFiles().orEmpty().sumOf { f ->
                            f.length()
                        }
                }
            }
        }
        // One part over the size at most, which the next one writes over.
        assertTrue("$onDisk bytes", onDisk in 5..20_000)
    }

    @Test
    fun aCancelledReadingGivesNothingMore() {
        val scratch = folder.newFolder()
        var given = 0
        runBlocking {
            val reading =
                launch {
                    XmlSource({ whole.byteInputStream() }, scratch).each {
                        given++
                        if (it is BackupRecord.Sms) currentCoroutineContext().cancel()
                    }
                }
            reading.join()
            assertTrue(reading.isCancelled)
        }
        assertEquals(2, given)
        assertTrue(scratch.list().orEmpty().isEmpty())
    }
}
