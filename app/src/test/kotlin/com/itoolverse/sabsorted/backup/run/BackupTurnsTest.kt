package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.exactPrintOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BackupTurnsTest {
    @get:Rule
    val world = BackupWorld()

    // Holds the run at the first read of a message until [until] is done.
    private fun holdAtFirstRead(until: CompletableDeferred<Unit>): CompletableDeferred<Unit> {
        val reached = CompletableDeferred<Unit>()
        world.store.afterRead = {
            if (reached.complete(Unit)) until.await()
        }
        return reached
    }

    @Test
    fun `a second run beside a running one leaves it to do the work`() =
        runBlocking {
            world.messages(2)
            val go = CompletableDeferred<Unit>()
            val reached = holdAtFirstRead(go)
            val first = async { world.runner.run(RunReason.ASKED) }
            reached.await()

            assertEquals(RunEnd.Busy, world.runner.run(RunReason.WEEKLY))
            go.complete(Unit)

            assertEquals(RunEnd.Done, first.await())
            assertEquals(1, world.folder.files.size)
        }

    @Test
    fun `asked to stop, a run ends between two messages, lets the work be done and starts again`() =
        runBlocking {
            world.messages(3)
            val go = CompletableDeferred<Unit>()
            val reached = holdAtFirstRead(go)
            val run = async { world.runner.run(RunReason.ASKED) }
            reached.await()
            var filesDuring = -1

            val stop =
                async {
                    world.runner.stopFor {
                        filesDuring = world.folder.files.size
                        world.remove(2)
                    }
                }
            yield()
            go.complete(Unit)
            stop.await()

            assertEquals(RunEnd.Done, run.await())
            assertEquals(0, filesDuring)
            assertEquals(2, world.read(world.newest()).count { it is BackupRecord.Sms })
        }

    @Test
    fun `a passphrase set during a run ends it, and the new one is protected`() =
        runBlocking {
            world.messages(3)
            val go = CompletableDeferred<Unit>()
            val reached = holdAtFirstRead(go)
            val run = async { world.runner.run(RunReason.ASKED) }
            reached.await()
            val key =
                QuickKeys().derive(
                    "made up".toCharArray(),
                    ByteArray(16),
                    com.itoolverse.sabsorted.backup.file.Argon2Settings.DEFAULT,
                )

            val change = async { world.runner.stopFor { world.keyFile.write(Protection.Passphrase(key, null)) } }
            yield()
            go.complete(Unit)
            change.await()

            assertEquals(RunEnd.Done, run.await())
            assertTrue(world.records().single().isProtected)
            assertTrue(world.read(world.newest(), Unlock.Key(key)).isNotEmpty())
        }

    @Test
    fun `decisions go with their message's number, or by its prints when it is not in the file`() {
        world.messages(2)
        world.run()
        val prints = world.read(world.newest()).filterIsInstance<BackupRecord.Sms>()
        assertEquals(2, prints.size)
        val print = runBlocking { exactPrint(2) }
        world.write { db ->
            db.dao().insertNote(note(1, providerId = 2, exact = print, starred = 7, seq = 2))
            db.dao().insertNote(note(2, providerId = 1, exact = "another message", starred = 8, seq = 1))
            db.dao().insertNote(note(3, providerId = null, exact = "gone", starred = 9, seq = 3))
            db.dao().upsertSenderRule(SenderRuleRow("h:MADEUP", SenderList.BLOCKED, 5, null, 4))
        }

        world.nextDay()
        val file = world.read(world.newest())
        val notes = file.filterIsInstance<BackupRecord.MessageNote>()

        assertEquals(listOf(8L, 7L, 9L), notes.map { it.starredAt })
        assertEquals(listOf(null, 2, null), notes.map { it.n })
        assertEquals("another message", notes[0].exactPrint)
        assertEquals("sms", notes[0].kind)
        assertEquals(null, notes[1].exactPrint)
        assertEquals("money", notes[1].correctedCategory)
        assertEquals("blocked", file.filterIsInstance<BackupRecord.SenderNote>().single().list)
        assertTrue(
            file
                .filterIsInstance<BackupRecord.Settings>()
                .single()
                .values
                .isNotEmpty(),
        )
    }

    private suspend fun exactPrint(id: Long): String {
        val found = mutableListOf<String>()
        world.parts.content.messages { if (it.ref.id == id) found += it.exactPrint }
        return found.single()
    }

    @Suppress("LongParameterList")
    private fun note(
        id: Long,
        providerId: Long?,
        exact: String,
        starred: Long,
        seq: Long,
    ) = MessageDecisionRow(
        id = id,
        kind = MessageKind.SMS,
        providerId = providerId,
        fingerprint = "made-up $id",
        exactPrint = exact,
        recipe = 1,
        dateMs = 1,
        starredAt = starred,
        correctedCategory = Category.MONEY,
        decidedSeq = seq,
        changeSeq = seq,
    )

    @Test
    fun `a run that meets the clean-up at a start waits for it, and makes its backup`() =
        runBlocking {
            world.messages(2)
            world.parts.locks.backup
                .lock()
            val run = async { world.runner.run(RunReason.ASKED) }
            yield()
            assertFalse(run.isCompleted)

            world.parts.locks.backup
                .unlock()

            assertEquals(RunEnd.Done, run.await())
            assertEquals(1, world.folder.files.size)
        }

    @Test
    fun `a note made while a part could not be read still names its message`() {
        world.messages(0)
        val picture = world.content.filePart(1, 0, byteArrayOf(1, 2, 3))
        val text = textPart(1, "Made-up words")
        world.content.plainPart(1, 1)
        world.store.add(storedMms(parts = listOf(picture, text)))
        val unread = storedMms(parts = listOf(StoredPart(0, "image/jpeg", null, 0, null), text))
        world.write { db ->
            db.dao().insertNote(
                note(1, providerId = 1, exact = exactPrintOf(unread, OwnNumbers()), starred = 7, seq = 1)
                    .copy(kind = MessageKind.MMS),
            )
        }

        world.run()

        val found = world.read(world.newest()).filterIsInstance<BackupRecord.MessageNote>().single()
        assertEquals(1, found.n)
    }

    @Test
    fun `decisions, lists and settings are those at the end of the reading`() {
        world.messages(2)
        world.store.afterRead = {
            world.settings.update { it.copy(hideAmounts = true) }
        }

        world.run()

        val settings = world.read(world.newest()).filterIsInstance<BackupRecord.Settings>().single()
        assertEquals("true", settings.values["hide_amounts"])
    }

    @Test
    fun `back up now during another run waits for it and takes its answer`() =
        runBlocking {
            world.messages(2)
            val go = CompletableDeferred<Unit>()
            val reached = holdAtFirstRead(go)
            val weekly = async { world.runner.run(RunReason.WEEKLY) }
            reached.await()
            val asked = async { world.runner.run(RunReason.ASKED) }
            yield()
            assertFalse(asked.isCompleted)

            go.complete(Unit)

            assertEquals(RunEnd.Done, weekly.await())
            assertEquals(RunEnd.Done, asked.await())
            assertEquals(1, world.folder.files.size)
        }

    @Test
    fun `back up now runs itself when the run it waited for ended without an answer`() =
        runBlocking {
            world.messages(2)
            val go = CompletableDeferred<Unit>()
            val reached = holdAtFirstRead(go)
            val weekly = launch { world.runner.run(RunReason.WEEKLY) }
            reached.await()
            val asked = async { world.runner.run(RunReason.ASKED) }
            yield()

            weekly.cancel()
            go.complete(Unit)

            assertEquals(RunEnd.Done, asked.await())
            assertEquals(1, world.folder.files.size)
        }

    @Test
    fun `a change told during a run is not taken as held by it`() =
        runBlocking {
            world.messages(2)
            val go = CompletableDeferred<Unit>()
            val reached = holdAtFirstRead(go)
            val first = async { world.runner.run(RunReason.WEEKLY) }
            reached.await()
            world.runner.changed()
            val again = async { world.runner.runForChange() }
            yield()

            go.complete(Unit)
            first.await()
            again.await()

            assertEquals(2, world.folder.files.size)
        }

    @Test
    fun `a cancellation after the file was found good is not swallowed`() {
        world.notSavedFails = { CancellationException("made-up") }

        assertThrows(CancellationException::class.java) { world.run() }
    }

    @Test
    fun `a note made while the messages are read is given to its message`() {
        world.messages(2)
        val print = runBlocking { exactPrint(2) }
        var isMade = false
        world.store.afterRead = {
            if (!isMade) {
                isMade = true
                world.parts.databases.requireUser { db ->
                    db.dao().insertNote(note(1, providerId = 2, exact = print, starred = 7, seq = 1))
                }
            }
        }

        world.run()

        val found = world.read(world.newest()).filterIsInstance<BackupRecord.MessageNote>().single()
        assertEquals(2, found.n)
    }

    @Test
    fun `a note that is of another message by the end has no number`() {
        world.messages(2)
        val print = runBlocking { exactPrint(2) }
        world.write { db -> db.dao().insertNote(note(1, providerId = 2, exact = print, starred = 7, seq = 1)) }
        world.store.afterRead = {
            world.parts.databases.requireUser { db ->
                db.backups().messageNotes().forEach { db.dao().updateNote(it.copy(exactPrint = "another")) }
            }
        }

        world.run()

        val found = world.read(world.newest()).filterIsInstance<BackupRecord.MessageNote>().single()
        assertEquals(null, found.n)
    }

    @Test
    fun `a note of a country alone names its message too`() {
        world.messages(0)
        val picture = world.content.filePart(1, 0, byteArrayOf(1, 2, 3))
        val text = textPart(1, "Made-up words")
        world.content.plainPart(1, 1)
        world.store.add(storedMms(parts = listOf(picture, text)))
        // Made while a part could not be read, so that only the matching of the notes there were finds it.
        val unread = storedMms(parts = listOf(StoredPart(0, "image/jpeg", null, 0, null), text))
        world.write { db ->
            val row = note(1, providerId = 1, exact = exactPrintOf(unread, OwnNumbers()), starred = 7, seq = 1)
            db.dao().insertNote(
                row.copy(kind = MessageKind.MMS, starredAt = null, correctedCategory = null, country = "IN"),
            )
        }

        world.run()

        val found = world.read(world.newest()).filterIsInstance<BackupRecord.MessageNote>().single()
        assertEquals(1, found.n)
    }
}
