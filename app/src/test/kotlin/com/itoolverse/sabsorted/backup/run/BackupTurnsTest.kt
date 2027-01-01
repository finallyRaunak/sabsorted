package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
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
}
