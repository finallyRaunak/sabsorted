package com.itoolverse.sabsorted.removal

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.decisions.NoteSlot
import com.itoolverse.sabsorted.data.decisions.STAR
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.PictureNotice
import com.itoolverse.sabsorted.data.repository.Decided
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.StoredDecisionRepository
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.send.Forgotten
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val MINUTE = 60_000L
private const val TWIN = "Same made-up line."

class DeleteForeverTest {
    @get:Rule(order = 0)
    val sync = SyncWorld()

    @get:Rule(order = 1)
    val folder = TemporaryFolder()

    private val world by lazy { RemovalWorld(sync, folder.root) }

    @Test
    fun `the chosen message goes with all that is kept of it, and its twin stays`() =
        runBlocking<Unit> {
            val chosen = world.arrive(1, TWIN)
            val twin = world.arrive(2, TWIN)
            world.binned(chosen, twin)

            val end = world.delete(chosen)

            assertEquals(RemovalEnd(removed = 1), end)
            assertEquals(listOf("2 $TWIN"), world.bodies())
            assertNull(sync.noteAt(chosen.ref))
            assertNotNull(sync.noteAt(twin.ref)?.binAt)
            assertEquals(listOf(2L), sync.rows().map { it.providerId })
            assertEquals(listOf(AlertKey.Row(chosen.ref, chosen.dateMs)), world.alertsRemoved)
            assertTrue(world.work().isEmpty())
            assertTrue(
                sync.user
                    .removals()
                    .all()
                    .isEmpty(),
            )
            assertEquals(1, world.pauses)
            // Only the twin's words are left in the search index.
            world.restore(twin)
            assertEquals(1, world.found("same"))
        }

    @Test
    fun `a message that is not in the bin is not removed`() =
        runBlocking<Unit> {
            val message = world.arrive(1)

            val end = world.delete(message)

            assertEquals(RemovalEnd(kept = 1), end)
            assertTrue(world.deleted.isEmpty())
        }

    @Test
    fun `another message at the id of the chosen one stays`() =
        runBlocking<Unit> {
            val chosen = world.arrive(1)
            world.binned(chosen)
            val other = storedSms(id = 1, body = "A later made-up line.", dateMs = world.phone.now + 1)
            sync.store.replace(chosen.ref, other)

            val end = world.delete(chosen)

            assertEquals(1, end.kept)
            assertEquals(listOf("1 A later made-up line."), world.bodies())
            assertTrue(world.deleted.isEmpty())
        }

    @Test
    fun `a message that takes the id just before the delete is not hit`() =
        runBlocking<Unit> {
            val chosen = world.arrive(1)
            world.binned(chosen)
            val other = storedSms(id = 1, body = "A later made-up line.", dateMs = world.phone.now + 1)
            world.before = { if (it == "delete") sync.store.replace(chosen.ref, other) }

            world.watched { world.delete(chosen) }

            assertEquals(listOf("1 A later made-up line."), world.bodies())
            assertNull(sync.noteAt(chosen.ref)?.takeIf { it.binAt != null && it.exactPrint == sync.exactOf(other) })
        }

    @Test
    fun `a message taken out of the bin in between stays`() =
        runBlocking<Unit> {
            listOf("forget", "guard").forEachIndexed { index, at ->
                val message = world.arrive(index + 1L)
                world.binned(message)
                var isDone = false
                world.before = {
                    if (it == at && !isDone) {
                        isDone = true
                        runBlocking { world.restore(message) }
                    }
                }

                var end = RemovalEnd()
                world.watched { end = world.delete(message) }

                assertEquals(at, RemovalEnd(kept = 1), end)
                assertNotNull(at, world.now(message.ref))
                assertNotNull(at, sync.noteAt(message.ref)?.keptAt)
            }
            assertTrue(world.deleted.isEmpty())
        }

    @Test
    fun `a message taken out and binned again in between is not the one asked for`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            var isDone = false
            world.before = {
                if (it == "forget" && !isDone) {
                    isDone = true
                    runBlocking {
                        world.restore(message)
                        world.pass(1)
                        world.binned(message)
                    }
                }
            }

            var end = RemovalEnd()
            world.watched { end = world.delete(message) }

            assertEquals(RemovalEnd(kept = 1), end)
            assertTrue(world.deleted.isEmpty())
        }

    @Test
    fun `without the role nothing is asked for`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            world.phone.ready = false

            assertEquals(RemovalEnd(stopped = RemovalWait.NO_ROLE), world.delete(message))
            assertTrue(world.work().isEmpty())
        }

    @Test
    fun `a role lost on the way pauses, and it goes on when the role is back`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            world.before = {
                if (it == "forget") {
                    world.phone.ready = false
                    sync.store.ready = false
                }
            }

            var end = RemovalEnd()
            world.watched { end = world.delete(message) }

            assertEquals(RemovalWait.NO_ROLE, end.stopped)
            assertEquals(OperationState.PAUSED, world.work().single().state)
            assertTrue(world.deleted.isEmpty())

            world.before = {}
            world.phone.ready = true
            sync.store.ready = true
            world.removal.recover()

            assertNull(world.now(message.ref))
            assertTrue(world.work().isEmpty())
        }

    @Test
    fun `a silent store leaves the message waiting`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            world.before = { if (it == "read") sync.store.failNext = 1 }

            var end = RemovalEnd()
            world.watched { end = world.delete(message) }

            assertEquals(RemovalEnd(waiting = 1), end)
            assertTrue(world.deleted.isEmpty())

            world.before = {}
            world.removal.recover()

            assertNull(world.now(message.ref))
        }

    @Test
    fun `a message that is being sent waits`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            world.sends = { Forgotten.SENDING }

            assertEquals(RemovalEnd(waiting = 1), world.delete(message))
            assertTrue(world.deleted.isEmpty())

            world.sends = { Forgotten.FORGOTTEN }
            world.removal.recover()

            assertNull(world.now(message.ref))
            assertTrue(world.looks > 0)
        }

    @Test
    fun `a picture message waits for its download to end`() =
        runBlocking<Unit> {
            val notice =
                storedMms(id = 3, parts = emptyList(), notice = PictureNotice("made-up-tr", "http://mmsc.invalid/1", 9))
            sync.arrive(notice)
            world.binned(notice)
            world.isDownloadBusy = true

            assertEquals(RemovalEnd(waiting = 1), world.delete(notice))
            assertTrue(world.deleted.isEmpty())

            world.isDownloadBusy = false
            world.removal.recover()

            assertNull(world.now(notice.ref))
            assertEquals(2, world.ended)
        }

    @Test
    fun `a picture message with a part that cannot be read now is left waiting`() =
        runBlocking<Unit> {
            val whole = storedMms(id = 3, parts = listOf(filePart(0, "ab12")))
            sync.arrive(whole)
            world.binned(whole)
            sync.store.replace(whole.ref, storedMms(id = 3, parts = listOf(filePart(0, null, byteLength = 0))))

            assertEquals(RemovalEnd(waiting = 1), world.delete(whole))
            assertTrue(world.deleted.isEmpty())
        }

    @Test
    fun `an unfinished restore does not stop what is asked for by hand`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            world.isRestoring = true

            assertEquals(1, world.delete(message).removed)
        }

    @Test
    fun `many go in batches and the writer lock is free between them`() =
        runBlocking<Unit> {
            val messages = (1L..MANY).map { storedSms(id = it, dateMs = world.phone.now + it) }
            messages.forEach(sync.store::add)
            messages.forEach { message -> sync.addNote(message) { it.copy(binAt = world.phone.now) } }
            var heldAtStore = 0
            world.before = { if (it != "database" && sync.lock.isHeld) heldAtStore++ }

            var end = RemovalEnd()
            world.watched { end = world.removal.deleteForever(messages.map(sync::handle)) }

            assertEquals(MANY.toInt(), end.removed)
            assertTrue(world.bodies().isEmpty())
            assertEquals(0, heldAtStore)
        }

    @Test
    fun `while the delete of a notice is open, only that notice is not fetched`() =
        runBlocking<Unit> {
            fun notice(transaction: String) =
                storedMms(id = 3, parts = emptyList(), notice = PictureNotice(transaction, "http://mmsc.invalid/1", 9))
            val old = notice("made-up-tr-1")
            sync.arrive(old)
            world.binned(old)
            val deleting =
                BeingDeleted(sync.databases, sync.store) {
                    com.itoolverse.sabsorted.data.identity
                        .OwnNumbers()
                }
            var during = false
            world.before = { if (it == "forget") during = runBlocking { deleting.at(MessageKind.MMS, 3) } }
            // The process ends right after the store deleted the row.
            var ended = false
            world.before = {
                if (it == "forget") during = runBlocking { deleting.at(MessageKind.MMS, 3) }
                if (it == "deleted") {
                    ended = true
                    throw com.itoolverse.sabsorted.data.fake
                        .Died()
                }
            }
            world.watched { world.delete(old) }

            assertTrue(during)
            assertTrue(ended)
            assertFalse(world.work().isEmpty())
            sync.store.add(notice("made-up-tr-2"))
            assertFalse(deleting.at(MessageKind.MMS, 3))
        }

    private companion object {
        // Several batches. Ten thousand take a minute here, which is too long for a unit test.
        const val MANY = 350L
    }

    @Test
    fun `another binned message at the id of the chosen one stays`() =
        runBlocking<Unit> {
            val chosen = world.arrive(1)
            world.binned(chosen)
            sync.store.remove(chosen.ref)
            val other = world.arrive(1, "A later made-up line.", world.phone.now + 1)
            world.binned(other)

            assertEquals(RemovalEnd(kept = 1), world.delete(chosen))
            assertTrue(world.deleted.isEmpty())
        }

    @Test
    fun `an item that fails is left and the run goes on`() =
        runBlocking<Unit> {
            val first = world.arrive(1)
            val second = world.arrive(2)
            world.binned(first, second)
            var isFailed = false
            world.before = {
                if (it == "forget" && !isFailed) {
                    isFailed = true
                    error("made up")
                }
            }

            var end = RemovalEnd()
            world.watched { end = world.delete(first, second) }

            assertEquals(RemovalEnd(removed = 1, waiting = 1), end)
        }

    @Test
    fun `no backup is stopped for what cannot be deleted now`() =
        runBlocking<Unit> {
            val whole = storedMms(id = 3, parts = listOf(filePart(0, "ab12")))
            sync.arrive(whole)
            world.binned(whole)
            sync.store.replace(whole.ref, storedMms(id = 3, parts = listOf(filePart(0, null, byteLength = 0))))

            world.delete(whole)
            world.removal.recover()

            assertEquals(0, world.pauses)
        }

    @Test
    fun `a send record is ended only after the last look`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            var isDone = false
            world.before = {
                if (it == "guard" && !isDone) {
                    isDone = true
                    runBlocking { world.restore(message) }
                }
            }

            world.watched { world.delete(message) }

            assertTrue(world.forgotten.isEmpty())
        }

    @Test
    fun `taken out of the bin while the delete is under way, the person is told it is gone`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            val handle = sync.handle(message)
            var act: Deferred<Decided>? = null
            var isSettledInside = true
            world.duringDelete = {
                val asked = CoroutineScope(Dispatchers.Default).async { sync.decisions.takeOutOfBin(listOf(handle)) }
                act = asked
                isSettledInside = withTimeoutOrNull(500) { asked.await() } != null
            }

            assertEquals(1, world.delete(message).removed)

            assertFalse("the act went in between", isSettledInside)
            assertEquals(DecisionOutcome.MESSAGE_CHANGED, checkNotNull(act).await().outcome)
        }

    @Test
    fun `taken out of the bin right after the delete, the person is told it is gone`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            var said: DecisionOutcome? = null
            world.before = {
                if (it == "alert") {
                    said = runBlocking { sync.decisions.takeOutOfBin(listOf(sync.handle(message))).outcome }
                }
            }

            world.watched { world.delete(message) }

            assertEquals(DecisionOutcome.MESSAGE_CHANGED, said)
        }

    @Test
    fun `Undo after Delete forever says that the message is gone`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            val repository =
                StoredDecisionRepository(sync.databases, sync.decisions, sync.catchUp, { _, write -> write() }, {})
            val binned = repository.moveToBin(listOf(sync.handle(message)))
            val starred = repository.setStarred(sync.handle(message), true)
            world.delete(message)

            assertEquals(DecisionOutcome.MESSAGE_CHANGED, repository.undo(checkNotNull(binned.undo)))
            assertEquals(DecisionOutcome.MESSAGE_CHANGED, repository.undo(checkNotNull(starred.undo)))
            assertTrue(sync.allNotes().isEmpty())
        }

    // As an arrival in the chat, or an Undo, can meet a note that removal deleted a moment before.
    @Test
    fun `a note that went with its message reads as blank and takes no write`() =
        runBlocking<Unit> {
            val slot = NoteSlot(404, STAR, nowMs = 1)

            assertNull(slot.read(sync.user.dao()))
            slot.write(sync.user.dao(), 5, 1)

            assertTrue(sync.allNotes().isEmpty())
        }

    @Test
    fun `the row of a newcomer at the id is not dropped with the removed one`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            world.before = {
                if (it == "alert") runBlocking { world.arrive(1, "A later made-up line.", world.phone.now + 1) }
            }

            world.watched { world.delete(message) }

            assertEquals(listOf(1L), sync.rows().map { it.providerId })
        }

    @Test
    fun `an item that was not started keeps its note when its message is gone`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            world.sends = { Forgotten.SENDING }
            world.delete(message)
            sync.store.remove(message.ref)

            world.removal.recover()

            assertNotNull(sync.noteAt(message.ref)?.binAt)
        }

    // Each act is started while the store's delete is under way, and has to wait for it.
    @Test
    fun `binning again and Undo wait for a delete that is under way`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            val other = world.arrive(2)
            val starred = checkNotNull(sync.decisions.setStarred(sync.handle(other), true).undo)
            world.binned(message)
            val taken = checkNotNull(sync.decisions.takeOutOfBin(listOf(sync.handle(message))).undo)
            world.binned(message)
            val handle = sync.handle(message)
            val acts =
                listOf<Pair<String, suspend () -> Unit>>(
                    "binned again" to { sync.decisions.moveToBin(listOf(handle)) },
                    "Undo of a take-out" to { sync.decisions.undo(taken) },
                    "Undo of a star" to { sync.decisions.undo(starred) },
                )
            val wentIn = mutableListOf<String>()
            val started = mutableListOf<Deferred<Unit>>()
            world.duringDelete = {
                acts.forEach { (name, act) ->
                    val asked = CoroutineScope(Dispatchers.Default).async { act() }
                    started += asked
                    if (withTimeoutOrNull(200) { asked.await() } != null) wentIn += name
                }
            }

            world.delete(message)
            started.forEach { it.await() }

            assertEquals(3, started.size)
            assertEquals(emptyList<String>(), wentIn)
        }

    @Test
    fun `a delete that hangs does not hold up the arrival that leaves the archive`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            val archived = world.arrive(2)
            sync.decisions.setArchived(sync.rowOf(archived.ref).chatKey, true)
            world.binned(message)
            var isThrough = false
            world.duringDelete = {
                world.pass(MINUTE)
                val arrival =
                    CoroutineScope(Dispatchers.Default).async { world.arrive(3) }
                isThrough = withTimeoutOrNull(5_000) { arrival.await() } != null
            }

            world.delete(message)

            assertTrue(isThrough)
            assertNull(sync.noteAt(archived.ref)?.archivedAt)
        }

    @Test
    fun `Undo before the note of a removed message has gone says that it is gone`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            val repository = repository()
            val binned = repository.moveToBin(listOf(sync.handle(message)))
            var said: DecisionOutcome? = null
            world.before = {
                if (it == "alert") said = runBlocking { repository.undo(checkNotNull(binned.undo)) }
            }

            world.watched { world.delete(message) }

            assertEquals(DecisionOutcome.MESSAGE_CHANGED, said)
        }

    @Test
    fun `taking out several, one of them gone, says so, keeps Undo and shows the others`() =
        runBlocking<Unit> {
            val gone = world.arrive(1)
            val there = world.arrive(2)
            world.binned(gone, there)
            val handles = listOf(gone, there).map(sync::handle)
            world.delete(gone)

            val decided = repository().takeOutOfBin(handles)

            assertEquals(DecisionOutcome.MESSAGE_CHANGED, decided.outcome)
            assertNotNull(decided.undo)
            assertEquals(MessagePlace.INBOX, sync.rowOf(there.ref).placement)
        }

    @Test
    fun `one item that cannot be cleaned up does not keep the next from it before a backup is waited for`() =
        runBlocking<Unit> {
            val messages = (1L..3L).map { world.arrive(it) }
            world.binned(*messages.toTypedArray())
            world.sends = { Forgotten.SENDING }
            world.delete(*messages.toTypedArray())
            world.sends = { Forgotten.NONE }
            sync.user.useWriterConnection { connection ->
                connection.usePrepared("UPDATE delete_item SET started = 1 WHERE provider_id < 3") { it.step() }
            }
            messages.take(2).forEach { sync.store.remove(it.ref) }
            var isFailed = false
            world.before = {
                if (it == "alert" && !isFailed) {
                    isFailed = true
                    error("made up")
                }
            }
            var wasCleaned = false
            world.onPause = { wasCleaned = sync.noteAt(messages[1].ref) == null }

            world.watched { world.removal.recover() }

            assertTrue(isFailed)
            assertTrue(wasCleaned)
        }

    @Test
    fun `a look before the backup that fails does not end the run`() =
        runBlocking<Unit> {
            val first = world.arrive(1)
            val second = world.arrive(2)
            world.binned(first, second)
            var isFailed = false
            world.before = {
                if (it == "read" && !isFailed) {
                    isFailed = true
                    error("made up")
                }
            }

            var end = RemovalEnd()
            world.watched { end = world.delete(first, second) }

            assertTrue(isFailed)
            assertEquals(RemovalEnd(removed = 2), end)
        }

    @Test
    fun `when the look before a delete gets no answer, the backup is stopped all the same`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            // A backup has copied the message and is not done: stopped, it reads again.
            val copied = world.bodies()
            var isStopped = false
            world.onPause = { isStopped = true }
            sync.store.failNext = 1

            val end = world.delete(message)

            assertEquals(RemovalEnd(removed = 1), end)
            assertEquals(1, world.pauses)
            val published = if (isStopped) world.bodies() else copied
            assertTrue(published.isEmpty())
        }

    @Test
    fun `when the look before a delete fails, the backup is stopped all the same`() =
        runBlocking<Unit> {
            val message = world.arrive(1)
            world.binned(message)
            var isFailed = false
            world.before = {
                if (it == "read" && !isFailed) {
                    isFailed = true
                    error("made up")
                }
            }

            var end = RemovalEnd()
            world.watched { end = world.delete(message) }

            assertTrue(isFailed)
            assertEquals(RemovalEnd(removed = 1), end)
            assertEquals(1, world.pauses)
        }

    @Test
    fun `a message that could be deleted only after the first look waits for the next run`() =
        runBlocking<Unit> {
            val whole = storedMms(id = 3, parts = listOf(filePart(0, "ab12")))
            sync.arrive(whole)
            world.binned(whole)
            val unread = storedMms(id = 3, parts = listOf(filePart(0, null, byteLength = 0)))
            sync.store.replace(whole.ref, unread)
            var reads = 0
            world.before = {
                if (it == "read" && ++reads == 2) sync.store.replace(whole.ref, whole)
            }

            var end = RemovalEnd()
            world.watched { end = world.delete(whole) }

            assertEquals(RemovalEnd(waiting = 1), end)
            assertEquals(0, world.pauses)
            assertEquals(0, world.ended)
            assertTrue(world.forgotten.isEmpty())
            assertTrue(world.deleted.isEmpty())

            world.removal.recover()

            assertEquals(1, world.pauses)
            assertEquals(listOf(whole.ref), world.deleted)
        }

    @Test
    fun `a later unfinished removal that can go stops the backup though the first cannot`() =
        runBlocking<Unit> {
            val first = world.arrive(1)
            val second = world.arrive(2)
            world.binned(first, second)
            world.sends = { Forgotten.SENDING }
            world.delete(first)
            world.pass(1)
            world.delete(second)
            sync.store.remove(first.ref)
            world.sends = { Forgotten.NONE }
            val pauses = world.pauses

            world.removal.recover()

            assertEquals(pauses + 1, world.pauses)
            assertEquals(listOf(second.ref), world.deleted)
        }

    @Test
    fun `an item past the first hundred that can go stops the backup`() =
        runBlocking<Unit> {
            val messages = (1L..101L).map { world.arrive(it) }
            world.binned(*messages.toTypedArray())
            world.sends = { Forgotten.SENDING }
            world.delete(*messages.toTypedArray())
            val work = world.work().single()
            val last =
                sync.user
                    .removals()
                    .open(work.id, Long.MIN_VALUE, messages.size)
                    .last()
            messages.filter { it.ref.id != last.providerId }.forEach { sync.store.remove(it.ref) }
            world.sends = { Forgotten.NONE }

            world.removal.recover()

            assertEquals(listOf(last.providerId), world.deleted.map { it.id })
        }

    @Test
    fun `an item held by a restore stops no backup`() =
        runBlocking<Unit> {
            world.confirmed()
            val message = world.arrive(1)
            world.binned(message)
            world.pass(31 * DAY)
            world.sends = { Forgotten.SENDING }
            world.removal.emptyDue()
            world.sends = { Forgotten.NONE }
            world.isRestoring = true
            val pauses = world.pauses

            world.removal.recover()

            assertEquals(pauses, world.pauses)
            assertEquals(1, world.work().size)
        }

    private fun repository() =
        StoredDecisionRepository(sync.databases, sync.decisions, sync.catchUp, { _, write -> write() }, {})
}
