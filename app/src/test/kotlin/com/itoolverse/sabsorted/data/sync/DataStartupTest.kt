package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DataStartupTest {
    @get:Rule
    val world = SyncWorld()

    private fun sms(id: Long) =
        storedSms(id = id, address = phoneSender(id.toInt()), dateMs = MADE_UP_TIME + id * 1_000)

    private fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

    private fun key(sender: Int) = runBlocking { checkNotNull(world.rowOf(ref(sender.toLong())).senderKey) }

    private suspend fun state(key: SyncKey) = world.derived.dao().state(key)

    private suspend fun readIn() {
        (1L..3L).forEach { world.store.add(sms(it)) }
        world.import.run()
        world.sorted = 0
    }

    /** A decision without its catch-up, a contact with a new name, a new and a removed message. */
    private suspend fun makeWorkDue() {
        readIn()
        world.decisions.setOnList(key(1), SenderList.BLOCKED, true)
        world.phone.contacts = listOf(Contact(phoneSender(2), "Made-up name"))
        world.store.remove(ref(3))
        world.store.add(sms(4))
    }

    @Test
    fun `the first start asks for the import and takes the empty index for nothing`() =
        runBlocking<Unit> {
            world.store.add(sms(1))
            var walked = false
            world.store.onCall = { if (it == "stubs") walked = true }

            val result = world.startup.run()

            assertEquals(emptySet<StartStep>(), result.failed)
            assertTrue(result.isImportDue)
            assertFalse(result.isComplete)
            assertEquals(1, world.imports.starts)
            assertEquals("not run in here", emptyList<Any>(), world.rows())
            assertNull(state(SyncKey.IMPORT_FINISHED))
            assertFalse("no pass over an index that is not filled", walked)
        }

    @Test
    fun `a later start does all that is due`() =
        runBlocking<Unit> {
            makeWorkDue()

            val result = world.startup.run()

            assertEquals(emptySet<StartStep>(), result.failed)
            assertTrue(result.isComplete)
            assertFalse(result.isImportDue)
            assertEquals(0, world.imports.starts)
            assertEquals(MessagePlace.BLOCKED, world.rowOf(ref(1)).placement)
            assertEquals(listOf(1L, 2L, 4L), world.rows().map { it.providerId }.sorted())
            assertEquals(List(3) { RULE_VERSION }, world.rows().map { it.ruleVersion })
            assertNull(state(SyncKey.INDEX_CLEANUP_DUE))
        }

    @Test
    fun `an index replaced while the start runs is imported, and the start is not complete`() =
        runBlocking<Unit> {
            readIn()
            world.phone.onContactsRead = { world.replaceDerived() }

            val result = world.startup.run()

            assertTrue(result.isImportDue)
            assertFalse(result.isComplete)
        }

    @Test
    fun `without access only the decisions are brought up`() =
        runBlocking<Unit> {
            makeWorkDue()
            world.phone.ready = false
            world.store.ready = false
            val contactReads = world.phone.contactReads
            var calls = 0
            world.store.onCall = { calls++ }

            val result = world.startup.run()

            assertFalse(result.hadAccess)
            assertFalse(result.isComplete)
            assertEquals(MessagePlace.BLOCKED, world.rowOf(ref(1)).placement)
            assertEquals(0, calls)
            assertEquals(contactReads, world.phone.contactReads)
            assertEquals(0, world.imports.starts)
        }

    @Test
    fun `contacts that fail are told, and the other steps are done`() =
        runBlocking<Unit> {
            readIn()
            // Nothing new: the pass reads no contacts, and the failure meets the comparison.
            world.store.remove(ref(3))
            world.phone.contactFailures = 1

            val result = world.startup.run()

            assertEquals(setOf(StartStep.CONTACTS), result.failed)
            assertFalse(result.isComplete)
            assertEquals(listOf(1L, 2L), world.rows().map { it.providerId }.sorted())
            assertNull(state(SyncKey.INDEX_CLEANUP_DUE))
        }

    @Test
    fun `a changed own number that is not done is said, and the other steps run`() =
        runBlocking<Unit> {
            makeWorkDue()
            world.reported = mapOf(1 to phoneSender(9))
            world.phoneState.writable = false

            val result = world.startup.run()

            assertEquals(setOf(StartStep.OWN_NUMBERS), result.failed)
            assertFalse(result.isComplete)
            assertEquals(MessagePlace.BLOCKED, world.rowOf(ref(1)).placement)
        }

    @Test
    fun `two calls at once are one run, and a later call is another`() =
        runBlocking<Unit> {
            readIn()
            var runs = 0
            val gate = CompletableDeferred<Unit>()
            world.onAskedForNumbers = {
                runs++
                gate.await()
            }

            val calls = List(2) { async { world.startup.run() } }
            repeat(5) { yield() }
            gate.complete(Unit)
            val results = calls.awaitAll()

            assertEquals(1, runs)
            assertTrue(results.all { it.isComplete })
            world.startup.run()
            assertEquals(2, runs)
        }

    // The start is also what an opening of the app runs, so a later one has to take in all that an opening would.
    @Test
    fun `a later run takes in new messages and contact names, also once access has come`() =
        runBlocking<Unit> {
            readIn()
            world.phone.ready = false
            world.store.ready = false
            world.startup.run()
            world.store.add(sms(4))
            world.phone.contacts = listOf(Contact(phoneSender(2), "Made-up name"))
            world.phone.ready = true
            world.store.ready = true

            val result = world.startup.run()

            assertTrue(result.isComplete)
            assertEquals(listOf(1L, 2L, 3L, 4L), world.rows().map { it.providerId }.sorted())
            val known = world.derived.dao().knownContacts()
            assertEquals(listOf("Made-up name"), known.map { it.name })
        }

    @Test
    fun `a call made while a run without access goes on is run again`() =
        runBlocking<Unit> {
            readIn()
            val gate = CompletableDeferred<Unit>()
            world.phone.ready = false
            val lockHolder = async { world.lock.withLock { gate.await() } }
            yield()
            val first = async { world.startup.run() }
            repeat(5) { yield() }
            world.phone.ready = true
            val second = async { world.startup.run() }
            repeat(5) { yield() }
            gate.complete(Unit)
            lockHolder.await()

            assertFalse(first.await().hadAccess)
            assertTrue(second.await().hadAccess)
        }

    @Test
    fun `a SIM of another country places every row again`() =
        runBlocking<Unit> {
            readIn()
            world.phone.countries = mapOf(7 to "GB")

            assertTrue(world.startup.run().isComplete)

            assertEquals(true.toString(), state(SyncKey.ANY_ABROAD))
        }
}
