package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch
import com.itoolverse.sabsorted.data.derived.HitFilter
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val CODE_TEXT = "482915 is your OTP to sign in. Do not share it."

class AddedMessagesTest {
    @get:Rule
    val world = SyncWorld()

    private val old = storedSms(id = 7, body = "An older made-up line.")

    // What a restore does inside the hold.
    private suspend fun add(vararg messages: StoredMessage): WriteResult =
        world.writer.addLocked {
            messages.forEach(world.store::add)
            messages.toList()
        }

    // Recent and unread, which for an arrival would still be owed its sound.
    private fun recentCode(id: Long = 1): StoredMessage {
        world.ringClock = world.phone.now
        return storedSms(id = id, body = CODE_TEXT, dateMs = world.phone.now - 1_000)
    }

    private suspend fun archivedChat(): String {
        world.arrive(old)
        val chat = world.rowOf(old.ref).chatKey
        world.decisions.setArchived(chat, true)
        world.catchUp.run()
        return chat
    }

    private suspend fun isArchived() = world.noteAt(old.ref)?.archivedAt != null

    @Test
    fun `an added message gets an unsorted row that counts as alerted`() =
        runBlocking<Unit> {
            val message = recentCode()

            assertEquals(WriteResult.WRITTEN, add(message))

            val row = world.rowOf(message.ref)
            assertNull(row.ruleCategory)
            assertNull(row.category)
            assertEquals(0, row.ruleVersion)
            assertTrue(row.codeAlerted)
            assertEquals(MessagePlace.INBOX, row.placement)
            assertEquals(0, world.sorted)
            assertTrue(world.sortedRefs.isEmpty())
            val hits = world.derived.search().hits(HitFilter("482915"), 2)
            assertEquals(listOf(row.rowId), hits.map { it.rowId })
        }

    @Test
    fun `the person's decisions apply to an added message at once`() =
        runBlocking<Unit> {
            world.arrive(old)
            world.decisions.setOnList(checkNotNull(world.rowOf(old.ref).senderKey), SenderList.BLOCKED, true)

            add(storedSms(id = 1))

            assertEquals(MessagePlace.BLOCKED, world.rowOf(storedSms(id = 1).ref).placement)
        }

    @Test
    fun `a later sync sorts an added code and it still does not ring`() =
        runBlocking<Unit> {
            val message = recentCode()
            add(message)

            world.sync.onAppOpened()

            val row = world.rowOf(message.ref)
            assertNotNull(row.ruleCategory)
            assertTrue(row.codeProtected)
            assertTrue(row.codeAlerted)
            assertEquals(1, world.rows().size)
        }

    @Test
    fun `an added message leaves its chat in the archive`() =
        runBlocking<Unit> {
            archivedChat()
            val newer = storedSms(id = 1, dateMs = world.phone.now + 1)

            add(newer)
            world.sync.onAppOpened()
            world.writer.write(listOf(newer), Origin.NEW)

            assertTrue(isArchived())
            assertEquals(MessagePlace.ARCHIVE, world.rowOf(old.ref).placement)
        }

    @Test
    fun `a sync that runs beside the hold writes no second row and takes nothing out of the archive`() =
        runBlocking<Unit> {
            archivedChat()
            val newer = storedSms(id = 1, dateMs = world.phone.now + 1)

            coroutineScope {
                var beside: Deferred<WriteResult>? = null
                world.writer.addLocked {
                    world.store.add(newer)
                    beside = async(Dispatchers.Default) { world.writer.write(listOf(newer), Origin.NEW) }
                    delay(BESIDE_MS)
                    listOf(newer)
                }
                assertEquals(WriteResult.WRITTEN, checkNotNull(beside).await())
            }

            assertEquals(listOf(1L, 7L), world.rows().map { it.providerId }.sorted())
            assertTrue(isArchived())
        }

    @Test
    fun `without access or a database nothing is inserted`() =
        runBlocking<Unit> {
            var calls = 0
            val insert: suspend () -> List<StoredMessage> = {
                calls++
                emptyList()
            }

            world.phone.ready = false
            assertEquals(WriteResult.NO_ACCESS, world.writer.addLocked(insert))
            world.phone.ready = true
            world.databases.userThere = false
            assertEquals(WriteResult.FAILED, world.writer.addLocked(insert))
            world.databases.userThere = true
            world.databases.derivedThere = false
            assertEquals(WriteResult.FAILED, world.writer.addLocked(insert))

            assertEquals(0, calls)
        }

    @Test
    fun `rows that cannot be written are made by the next sync, which rings nothing and moves nothing`() =
        runBlocking<Unit> {
            // A message without a row is left to the first import until that has run.
            world.import.run()
            archivedChat()
            val message = recentCode()
            val result =
                world.writer.addLocked {
                    world.store.add(message)
                    world.databases.derivedThere = false
                    listOf(message)
                }
            assertEquals(WriteResult.FAILED, result)
            world.databases.derivedThere = true
            assertFalse(world.rows().any { it.providerId == message.ref.id })

            world.sync.onAppOpened()

            assertTrue(world.rowOf(message.ref).codeAlerted)
            assertTrue(isArchived())
        }

    @Test
    fun `more than fifty in one hold is refused`() {
        val many = (1L..51L).map { storedSms(id = it) }.toTypedArray()

        assertThrows(IllegalStateException::class.java) { runBlocking { add(*many) } }
    }

    @Test
    fun `a caller cancelled during the insert leaves what got in noted`() =
        runBlocking<Unit> {
            world.import.run()
            archivedChat()
            val message = recentCode()
            val entered = CountDownLatch(1)
            val go = CountDownLatch(1)
            val adding =
                launch(Dispatchers.Default) {
                    world.writer.addLocked {
                        // As a write to the store does it: blocking, on another dispatcher.
                        withContext(Dispatchers.IO) {
                            world.store.add(message)
                            entered.countDown()
                            go.await()
                            listOf(message)
                        }
                    }
                }
            entered.await()
            adding.cancel()
            go.countDown()
            adding.join()

            world.sync.onAppOpened()

            assertTrue(world.rowOf(message.ref).codeAlerted)
            assertTrue(isArchived())
        }

    @Test
    fun `with nothing being added an arrival does not wait for the lock before the archive marks`() =
        runBlocking<Unit> {
            archivedChat()
            // One hold has come and gone.
            add(storedSms(id = 3, address = phoneSender(2)))
            val arrives = storedSms(id = 1, dateMs = world.phone.now + 1)
            world.store.add(arrives)

            var writing: Deferred<WriteResult>? = null
            coroutineScope {
                world.lock.withLock {
                    writing = async(Dispatchers.Default) { world.writer.write(listOf(arrives), Origin.NEW) }
                    withTimeout(WAIT_MS) { while (isArchived()) delay(POLL_MS) }
                }
            }

            assertEquals(WriteResult.WRITTEN, checkNotNull(writing).await())
        }

    @Test
    fun `a code that arrives at the id of an added message, with its text, rings`() =
        runBlocking<Unit> {
            val added = storedSms(id = 1, body = CODE_TEXT, dateMs = world.phone.now - 60_000)
            add(added)
            world.store.remove(added.ref)

            val again = recentCode()
            world.arrive(again)
            val second = recentCode(id = 2)
            world.arrive(second)

            assertFalse(world.rowOf(again.ref).codeAlerted)
            assertFalse(world.rowOf(second.ref).codeAlerted)
        }

    // Not told from an arrival: the data model accepts that such a code may ring once.
    @Test
    fun `a death after the insert is healed by the next sync`() =
        runBlocking<Unit> {
            world.import.run()
            val message = recentCode()
            runCatching {
                world.writer.addLocked {
                    world.store.add(message)
                    error("the process ends here")
                }
            }
            world.restart()

            world.sync.onAppOpened()

            assertEquals(listOf(message.ref.id), world.rows().map { it.providerId })
            assertNotNull(world.rowOf(message.ref).ruleCategory)
        }

    @Test
    fun `a note that waits for an added message is applied by a later sync`() =
        runBlocking<Unit> {
            val message = storedSms(id = 1)
            val id = world.addNote(message, providerId = null) { it.copy(starredAt = 5, unmatchedSince = 5) }

            assertEquals(WriteResult.WRITTEN, add(message))
            assertNull(world.noteById(id).providerId)

            world.sync.onAppOpened()

            assertEquals(message.ref.id, world.noteById(id).providerId)
        }

    @Test
    fun `the note of another message at a reused id gives way`() =
        runBlocking<Unit> {
            val gone = storedSms(id = 1, body = "A deleted made-up line.")
            val id = world.addNote(gone) { it.copy(starredAt = 5) }

            add(storedSms(id = 1))

            assertNull(world.noteById(id).providerId)
            assertNull(world.noteAt(storedSms(id = 1).ref)?.starredAt)
        }

    private companion object {
        /** Long enough for a write that does not wait for the hold to get to the archive marks. */
        const val BESIDE_MS = 500L
        const val WAIT_MS = 5_000L
        const val POLL_MS = 10L
    }
}
