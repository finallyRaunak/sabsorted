package com.itoolverse.sabsorted.data.user

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.db.openUser
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.fake.CrashingDriver
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.di.beingDeleted
import com.itoolverse.sabsorted.removal.BeingDeleted
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemovalDaoTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val database by lazy { openUser(folder.newFolder().resolve("user.db").path, CrashingDriver()) }
    private val databases by lazy { OpenDatabases({ database }, { error("no derived data here") }) }

    @After
    fun close() = database.close()

    private fun removal(
        state: OperationState,
        type: OperationType = OperationType.DELETE_FOREVER,
        isDone: Boolean = false,
    ) = runBlocking {
        database.sends().insertOperation(OperationRow(1, type, state, "made up", 0, 0))
        database.useWriterConnection { connection ->
            connection.usePrepared(
                "INSERT INTO delete_item (operation_id, decision_id, kind, provider_id, exact_print, automatic, " +
                    "bin_at, started, done) VALUES (1, 1, 'MMS', 7, 'p', 0, NULL, 0, ${if (isDone) 1 else 0})",
            ) { it.step() }
        }
    }

    private fun isAsked(
        id: Long = 7,
        kind: MessageKind = MessageKind.MMS,
    ) = runBlocking { databases.requireUser { it.removals().openPrints(kind, id) }.isNotEmpty() }

    // The store does not answer, so that only the database tells.
    private fun isHeldUp(): Boolean {
        val store = FakeMessageStore().apply { ready = false }
        return runBlocking { beingDeleted(BeingDeleted(databases, store) { OwnNumbers() })(7) }
    }

    @Test
    fun `an item of an unfinished removal that is not done is being deleted`() {
        removal(OperationState.PAUSED)

        assertTrue(isAsked())
        assertFalse(isAsked(id = 8))
        assertFalse(isAsked(kind = MessageKind.SMS))
        assertTrue(runBlocking { isHeldUp() })
    }

    @Test
    fun `a finished removal deletes nothing any more`() {
        removal(OperationState.DONE)

        assertFalse(isAsked())
    }

    // It is over, so the notice may be fetched.
    @Test
    fun `a failed removal deletes nothing any more`() {
        removal(OperationState.FAILED)

        assertFalse(isAsked())
    }

    @Test
    fun `a done item is not being deleted`() {
        removal(OperationState.RUNNING, isDone = true)

        assertFalse(isAsked())
    }

    @Test
    fun `work of another kind does not count`() {
        removal(OperationState.RUNNING, type = OperationType.RESTORE)

        assertFalse(isAsked())
    }

    @Test
    fun `without the database no message is held up`() {
        removal(OperationState.RUNNING)
        databases.userThere = false

        assertFalse(runBlocking { isHeldUp() })
    }

    private fun note(
        providerId: Long?,
        print: String = "p",
    ) = runBlocking {
        database.dao().insertNote(
            MessageDecisionRow(
                kind = MessageKind.SMS,
                providerId = providerId,
                fingerprint = "f",
                exactPrint = print,
                recipe = 1,
                dateMs = 0,
                binAt = 10,
                changeSeq = 1,
            ),
        )
    }

    private fun notes(id: Long) = runBlocking { database.dao().notesById(listOf(id)) }

    @Test
    fun `a note is deleted only while it holds the print of the removed message`() {
        val id = note(providerId = 1)

        runBlocking { database.removals().deleteNote(id, "another") }
        assertTrue(notes(id).isNotEmpty())

        runBlocking { database.removals().deleteNote(id, "p") }
        assertTrue(notes(id).isEmpty())
    }

    @Test
    fun `a bin note that waits for its message is not due`() {
        note(providerId = null)

        assertFalse(runBlocking { database.removals().hasDue(20) })
        runBlocking {
            database.sends().insertOperation(
                OperationRow(2, OperationType.DELETE_FOREVER, OperationState.RUNNING, "made up", 0, 0),
            )
            database.removals().addDue(2, 20)
        }
        assertTrue(runBlocking { database.removals().open(2, Long.MIN_VALUE, 10) }.isEmpty())
    }
}
