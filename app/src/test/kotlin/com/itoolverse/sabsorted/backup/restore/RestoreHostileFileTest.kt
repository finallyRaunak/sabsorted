// A file made to fill the memory or the disk, or to be added again at each restore.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.RecordSource
import com.itoolverse.sabsorted.backup.file.SkipReason
import com.itoolverse.sabsorted.backup.xml.XmlSource
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

private const val MILLION = 1_000_000
private const val TOO_LONG = 500_001

class RestoreHostileFileTest {
    @get:Rule
    internal val world = RestoreWorld()

    private fun chats(count: Int) =
        Array<BackupRecord>(count) { BackupRecord.ChatNote(("$it").padEnd(MILLION, 'a'), pinnedAt = TIME) }

    private fun settings() = BackupRecord.Settings(mapOf("signature" to "a".repeat(3 * MILLION)))

    private fun waiting(
        it: Int,
        print: String = "made-up",
    ) = BackupRecord.MessageNote(kind = "sms", fingerprint = "f$it", exactPrint = print, date = TIME, starredAt = TIME)

    // Read from the list, with [each] told of every record before it is taken.
    private fun RestoreWorld.watch(each: suspend (BackupRecord) -> Unit) {
        val records = files.file.records
        files.real = {
            object : RecordSource {
                override val id = byteArrayOf(1, 2, 3)

                override suspend fun each(take: suspend (BackupRecord) -> Unit): ReadEnd {
                    records.forEach {
                        each(it)
                        take(it)
                    }
                    return ReadEnd.Complete(records.count { it is BackupRecord.Sms }, emptyMap())
                }
            }
        }
    }

    @Test
    fun moreChoicesThanCanBeHeldRefuseTheFile() =
        world.run {
            file(sms(1), *chats(9))

            val looked = look()

            assertEquals(FileProblem.OVER_LIMIT, (looked as Looked.Refused).problem)
        }

    @Test
    fun manyChoicesWithinTheLimitAreTaken() =
        world.run {
            file(sms(1), *chats(7))
            assertTrue(look() is Looked.Ready)

            // Settings take the place of those before, and are not held twice.
            file(sms(1), settings(), settings(), settings())
            assertTrue(look() is Looked.Ready)
        }

    @Test
    fun longNotesAreNotGatheredByTheirNumberAlone() {
        val batch = NoteBatch()
        val long = waiting(1, "a".repeat(MILLION / 2))
        assertTrue(batch.add(long))
        batch.clear()
        repeat(NOTES_AT_ONCE - 1) { assertTrue(!batch.add(waiting(it))) }
        assertTrue(batch.add(waiting(NOTES_AT_ONCE)))
    }

    @Test
    fun longAddressesCountTowardsTheMessagesHeld() =
        world.run {
            val address = "a".repeat(MILLION * 3 / 10)
            file(sms(1, address = address), sms(2, address = address), sms(3))
            val atThird = mutableSetOf<Int>()
            watch { if (it is BackupRecord.Sms && it.n == 3) atThird += messages().size }

            restore()

            assertTrue("$atThird", 2 in atThird)
        }

    @Test
    fun aLookStopsBeforeTheWorkingFileFillsThePhone() =
        world.run {
            listOf(150 to "a".repeat(MILLION), 3_000 to "short").forEach { (count, print) ->
                file(sms(1), *Array(count) { waiting(it, print) })
                var taken = 0
                free = Long.MAX_VALUE
                watch {
                    if (it is BackupRecord.MessageNote) {
                        free = 0
                        taken++
                    }
                }

                val looked = look()

                assertEquals(RestoreProblem.STORAGE_FULL, (looked as Looked.Unable).problem)
                assertTrue("$taken notes of ${print.length}", taken <= 500)
            }
        }

    @Test
    fun aRunLooksForRoomAtNotesToo() =
        world.run {
            file(*Array(3_000) { waiting(it) })
            check(engine.begin(look(), false))
            free = 0

            engine.goOn()

            assertEquals(OperationState.PAUSED to RestoreProblem.STORAGE_FULL.name, state() to problem())
        }

    @Test
    fun noNoteIsWrittenDownWithNoRoomLeft() =
        world.run {
            file(sms(1), *Array(100) { waiting(it) })
            check(engine.begin(look(), false))
            var reads = 0
            files.onRead = { if (++reads == 3) free = 0 }

            engine.goOn()

            assertEquals(OperationState.PAUSED to RestoreProblem.STORAGE_FULL.name, state() to problem())
            assertTrue(sync.allNotes().isEmpty())
        }

    @Test
    fun aBodyTooLongToReadBackIsSkippedAndNeverAdded() =
        world.run {
            file(sms(1, body = "a".repeat(TOO_LONG)), sms(2), sms(3, body = "b".repeat(TOO_LONG - 1)))
            val counts = counts()
            assertEquals(2 to 1, counts.inFile to counts.skippedInFile[SkipReason.OVER_LIMIT])

            restore()

            assertEquals(2, messages().size)
            assertEquals(1, lastState().skipped)
            restore()
            assertEquals(2, messages().size)
        }

    @Test
    fun aDamagedFileWithATooLongBodyKeepsOnlyWhatWasProved() =
        world.run {
            file(sms(1, body = "a".repeat(TOO_LONG)), sms(2), sms(3))
            files.file = FakeFile(files.file.records, damagedAfter = 2)

            restore(messagesOnly = true)

            assertEquals(listOf("Made-up message 2"), messages().map { it.body })
        }

    @Test
    fun aTooLongBodyOfAnXmlFileIsNeverAdded() =
        world.run {
            val xml =
                "<smses><sms address=\"${phoneSender(1)}\" date=\"$TIME\" type=\"1\" read=\"1\" " +
                    "body=\"${"a".repeat(TOO_LONG)}\" /></smses>"
            files.real = {
                XmlSource({ xml.byteInputStream() }, File(scratchFolder, "xml"), room = { true })
            }

            repeat(2) { restore(RestoreSource.XML) }

            assertTrue(messages().isEmpty())
            assertEquals(1, lastState().skipped)
        }
}
