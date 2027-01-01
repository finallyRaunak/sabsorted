package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.repository.SearchFilter
import com.itoolverse.sabsorted.data.repository.StoredSearchRepository
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

internal suspend fun SyncWorld.ownNumbersKnown() = phoneState.state.first().ownNumbers

internal suspend fun SyncWorld.unfinished() = phoneState.state.first().ownNumbersUnfinished

class OwnNumberChangeTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun filled() = Group(world).also { it.fill() }

    private suspend fun lastChange() = checkNotNull(world.user.dao().info()).lastChange

    @Test
    fun `pins, mutes and notes follow a number that becomes known`() =
        runBlocking<Unit> {
            val group = filled()
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            group.assertFollowed("first known")
        }

    // The alert's file holds the keys of muted groups. Told with no lock held: who is told may wait for either.
    @Test
    fun `chats that were renamed are told once the change is over, and nothing else is`() =
        runBlocking<Unit> {
            filled()
            var told = 0
            var isLocked = false
            world.onRenamed = {
                told++
                isLocked = world.lock.isHeld
            }
            world.reported = OWN_NUMBERS

            world.ownNumbers.run()
            assertEquals(1, told)
            assertFalse("the writer lock is free", isLocked)

            world.ownNumbers.run()
            assertEquals("nothing renamed", 1, told)
        }

    // Marks of the pages done have moved by then, and the file still has their old keys.
    @Test
    fun `a rename that is cancelled half way is told all the same`() {
        var told = 0
        runBlocking {
            filled()
            world.onRenamed = { told++ }
            world.reported = OWN_NUMBERS
            world.store.onCall = { if (it == "read") throw CancellationException("made up") }
        }

        assertThrows(CancellationException::class.java) { runBlocking { world.ownNumbers.run() } }

        assertEquals(1, told)
    }

    @Test
    fun `asked again, nothing is written`() =
        runBlocking<Unit> {
            val group = filled()
            world.reported = OWN_NUMBERS
            world.ownNumbers.run()
            val changes = lastChange()

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())
            // Also when the numbers were not saved as known and all is gone through again.
            world.phoneState.forgetOwnNumbers()
            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            assertEquals(changes, lastChange())
            group.assertFollowed("again")
        }

    @Test
    fun `a phone that tells no number takes none away`() =
        runBlocking<Unit> {
            filled()
            world.reported = OWN_NUMBERS
            world.ownNumbers.run()

            for (told in listOf(null, emptyMap(), mapOf(1 to " "))) {
                world.reported = told
                assertEquals(PassEnd.CLEAN, world.ownNumbers.run())
                assertEquals(OWN_NUMBERS, world.ownNumbersKnown())
            }
        }

    @Test
    fun `numbers that cannot be saved are not taken as known, and the next run ends the work`() =
        runBlocking<Unit> {
            val group = filled()
            world.reported = OWN_NUMBERS
            world.phoneState.writable = false

            assertEquals(PassEnd.FAILED, world.ownNumbers.run())
            assertEquals(emptyMap<Int, String>(), world.ownNumbersKnown())

            world.phoneState.writable = true
            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())
            group.assertFollowed("second run")
        }

    @Test
    fun `without access the number is saved, and the rest is done by the next run`() =
        runBlocking<Unit> {
            val group = filled()
            world.reported = OWN_NUMBERS
            world.store.ready = false

            assertEquals(PassEnd.NO_ACCESS, world.ownNumbers.run())

            assertEquals(OWN_NUMBERS, world.ownNumbersKnown())
            assertTrue(world.unfinished())
            assertNotNull(group.chat(group.before)?.pinnedAt)

            world.store.ready = true
            world.reported = null
            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())
            group.assertFollowed("with access")
            assertFalse(world.unfinished())
        }

    @Test
    fun `a row follows also while a part of its message cannot be read`() =
        runBlocking<Unit> {
            val group = filled()
            val was = group.plain
            val part = filePart(1, sha256 = null, byteLength = 0)
            val unread =
                storedMms(
                    was.ref.id,
                    was.parties,
                    was.dateMs,
                    was.box,
                    parts = was.parts + part,
                    threadId = was.threadId,
                )
            world.store.replace(was.ref, unread)
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            assertEquals(group.after, world.rowOf(was.ref).chatKey)
            assertNotNull(group.chat(group.after)?.pinnedAt)
            assertNotNull(group.chat(group.after)?.mutedAt)
            val search = StoredSearchRepository(world.databases, world.store, world.phone, { OwnNumbers(listOf(OWN)) })
            val found = search.search("made", SearchFilter(), null, 10).messages
            assertEquals(
                setOf(group.after),
                found.filter { it.handle.ref.kind == was.ref.kind }.map { it.chatKey }.toSet(),
            )
        }

    @Test
    fun `a row of another message at the id keeps its chat key`() =
        runBlocking<Unit> {
            val group = filled()
            val was = group.plain
            val another = listOf(Party(PartyRole.FROM, phoneSender(5)), Party(PartyRole.TO, OWN))
            world.store.replace(was.ref, storedMms(was.ref.id, another, was.dateMs, was.box, threadId = was.threadId))
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            assertEquals(group.before, world.rowOf(was.ref).chatKey)
        }

    @Test
    fun `notes follow also while derived db holds no rows`() =
        runBlocking<Unit> {
            val group = filled()
            world.loseDerived()
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            assertNotNull(group.chat(group.after)?.pinnedAt)
            world.import.run()
            assertEquals(MessagePlace.BIN, world.rowOf(group.binned.ref).placement)
        }

    @Test
    fun `a replaced number keeps the marks of the old chat and adds them to the new one`() =
        runBlocking<Unit> {
            val group = filled()
            world.reported = OWN_NUMBERS
            world.ownNumbers.run()
            world.reported = mapOf(1 to phoneSender(8))

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            // The old number is a member like any other now, and the chat is the one with it.
            val row = world.rowOf(group.plain.ref)
            assertEquals(group.before, row.chatKey)
            assertNotNull(group.chat(group.before)?.pinnedAt)
            assertNotNull(group.chat(group.after)?.pinnedAt)
            assertEquals(group.exact(group.binned), world.noteAt(group.binned.ref)?.exactPrint)
            assertEquals(MessagePlace.BIN, world.rowOf(group.binned.ref).placement)
        }

    @Test
    fun `an id that holds a message of another chat leaves the pin of the earlier chat`() =
        runBlocking<Unit> {
            fun mms(
                parties: List<Party>,
                dateMs: Long,
            ) = storedMms(id = 1, parties = parties, dateMs = dateMs)
            val first =
                mms(listOf(Party(PartyRole.FROM, phoneSender(1)), Party(PartyRole.TO, phoneSender(2))), MADE_UP_TIME)
            world.store.add(first)
            world.import.run()
            val chat = world.rowOf(first.ref).chatKey
            world.decisions.setPinned(chat, true)
            val second =
                mms(
                    listOf(
                        Party(PartyRole.FROM, phoneSender(3)),
                        Party(PartyRole.TO, OWN),
                        Party(PartyRole.TO, phoneSender(4)),
                    ),
                    MADE_UP_TIME + 5_000,
                )
            world.store.replace(first.ref, second)
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            val kept =
                world.user
                    .dao()
                    .chatDecisions(listOf(chat))
                    .single()
            assertNotNull(kept.pinnedAt)
        }

    @Test
    fun `a mark taken off the new chat is not put back by the old one`() =
        runBlocking<Unit> {
            val group = filled()
            // The person pinned and unpinned the chat as it is with the number left out.
            world.decisions.setPinned(group.after, true)
            world.decisions.setPinned(group.after, false)
            world.decisions.setGroupMuted(group.after, true)
            world.decisions.setGroupMuted(group.after, false)
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            assertNull(group.chat(group.after)?.pinnedAt)
            assertNull(group.chat(group.after)?.mutedAt)
        }

    @Test
    fun `without picture messages or marks of a chat, nothing is walked`() =
        runBlocking<Unit> {
            world.store.add(storedSms(id = 1, address = phoneSender(1), dateMs = MADE_UP_TIME))
            world.import.run()
            var walked = 0
            world.store.onCall = { if (it == "stubs") walked++ }
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            assertEquals(0, walked)
            assertEquals(OWN_NUMBERS, world.ownNumbersKnown())
            assertFalse(world.unfinished())
        }

    @Test
    fun `no picture message is read under the lock`() =
        runBlocking<Unit> {
            val group = filled()
            var locked = 0
            world.store.onCall = { if (it == "read" && world.lock.isHeld) locked++ }
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            assertEquals(0, locked)
            group.assertFollowed("read before the lock")
        }

    @Test
    fun `an id used again between the read and the lock keeps the row of its new message`() =
        runBlocking<Unit> {
            val group = filled()
            val new =
                storedMms(
                    id = group.plain.ref.id,
                    parties =
                        listOf(
                            Party(PartyRole.FROM, phoneSender(5)),
                            Party(PartyRole.TO, OWN),
                            Party(PartyRole.TO, phoneSender(6)),
                        ),
                    dateMs = MADE_UP_TIME + 9_000,
                )
            var isUsedAgain = false
            world.store.afterRead = {
                if (!isUsedAgain) {
                    isUsedAgain = true
                    world.store.replace(new.ref, new)
                    assertEquals(WriteResult.WRITTEN, world.writer.write(listOf(new), Origin.NEW))
                }
            }
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            val own = OwnNumbers(listOf(OWN))
            val row = world.rowOf(new.ref)
            val expected = printsOf(new, own).exact to KeyMaker(world.phone, own).chatKey(new, null)
            assertEquals(expected, row.exactPrint to row.chatKey)
            assertEquals(group.after, world.rowOf(group.binned.ref).chatKey)
            assertNotNull(group.chat(group.after)?.pinnedAt)
        }

    @Test
    fun `a received message and an act get in between two pages`() =
        runBlocking<Unit> {
            repeat(PICTURES) {
                world.store.add(
                    storedMms(
                        id = it + 1L,
                        parties = listOf(Party(PartyRole.FROM, phoneSender(1)), Party(PartyRole.TO, OWN)),
                        dateMs = MADE_UP_TIME + it * 1_000L,
                    ),
                )
            }
            world.import.run()
            val sms = storedSms(id = 1, address = phoneSender(3), dateMs = MADE_UP_TIME)
            var pages = 0
            var between: Boolean? = null
            world.store.onCall = { call ->
                if (call == "stubs" && ++pages == 2) {
                    between =
                        runBlocking {
                            withTimeoutOrNull(WAIT_MS) {
                                world.arrive(sms)
                                world.decisions.setStarred(world.handle(sms), true)
                                true
                            } == true
                        }
                }
            }
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            assertEquals(true, between)
            assertNotNull(world.noteAt(sms.ref)?.starredAt)
        }

    private companion object {
        /** More than one page of the walk. */
        const val PICTURES = 101
        const val WAIT_MS = 2_000L
    }
}
