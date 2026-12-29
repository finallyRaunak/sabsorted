// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Android can give the messages of a chat another thread id, also with nothing else changed.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

private fun sms(
    id: Long,
    thread: Long?,
    sender: Int = id.toInt(),
) = storedSms(
    id = id,
    address = phoneSender(sender),
    body = "Made-up line number $id.",
    dateMs = MADE_UP_TIME + id,
    threadId = thread,
)

private fun StoredMessage.inThread(thread: Long) =
    StoredMessage(ref, box, parties, body, dateMs, dateSentMs, isRead, subId, thread, subject, parts, notice)

// All of a row but its thread.
private fun MessageRow.rest() =
    listOf(rowId, providerId, exactPrint, chatKey, placement, category, reason, heldSeq, sortedAt, ruleVersion)

class ThreadChangeTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun imported(vararg threads: Long?) {
        threads.forEachIndexed { index, thread -> world.store.add(sms(index + 1L, thread)) }
        world.import.run()
        world.sorted = 0
    }

    private suspend fun threads() = world.rows().sortedBy { it.providerId }.map { it.threadId }

    @Test
    fun `another thread id is taken over in one pass, and nothing else of the row changes`() =
        runBlocking<Unit> {
            imported(1, 2, 3)
            check(world.decisions.moveToBin(listOf(world.handle(sms(2, 2)))).outcome == DecisionOutcome.DONE)
            check(world.decisions.setStarred(world.handle(sms(3, 3)), true).outcome == DecisionOutcome.DONE)
            world.catchUp.run()
            val before = world.rows().sortedBy { it.providerId }.map { it.rest() }
            val notes = world.allNotes()
            (1L..3L).forEach { world.store.replace(ref(it), sms(it, it + 100)) }

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(listOf<Long?>(101, 102, 103), threads())
            assertEquals(before, world.rows().sortedBy { it.providerId }.map { it.rest() })
            assertEquals(notes, world.allNotes())
            assertEquals(0, world.sorted)
            world.assertNothingLeft("after")
        }

    @Test
    fun `another message under the id and date, in another thread, is written as arrived`() =
        runBlocking<Unit> {
            imported(1)
            check(world.decisions.setStarred(world.handle(sms(1, 1)), true).outcome == DecisionOutcome.DONE)
            val other = sms(1, 9, sender = 8)
            world.store.replace(ref(1), other)

            assertEquals(PassEnd.CLEAN, world.pass.run())

            val row = world.rowOf(ref(1))
            assertEquals(world.exactOf(other) to 9L, row.exactPrint to row.threadId)
            assertEquals(1, world.sorted)
            assertEquals(listOf<Long?>(null), world.allNotes().map { it.providerId })
        }

    @Test
    fun `a thread id that was not known is taken over, and one the store lost is kept`() =
        runBlocking<Unit> {
            imported(null, 2)
            world.store.replace(ref(1), sms(1, 7))
            world.store.replace(ref(2), sms(2, null))

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(listOf<Long?>(7, 2), threads())
            assertEquals(0, world.sorted)
            world.store.messagesRead = 0
            world.assertNothingLeft("after")
            assertEquals(0, world.store.messagesRead)
        }

    @Test
    fun `thousands of new thread ids are taken over, a page at a time, with a new message among them`() =
        runBlocking<Unit> {
            val count = 2_000L
            (1..count).forEach { world.store.add(sms(it, it, sender = 1)) }
            world.import.run()
            world.sorted = 0
            (1..count).forEach { world.store.replace(ref(it), sms(it, it + 5_000, sender = 1)) }
            var holds = 0
            world.store.onCall = { method ->
                // Between two holds of the lock a new message comes in.
                if (method == "stubsAt" && ++holds == 3) world.store.add(sms(count + 1, 1))
            }

            assertEquals(PassEnd.CLEAN, world.pass.run())
            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals((count / SETTLED_AT_ONCE).toInt(), holds)
            assertEquals(count.toInt() + 1, world.rows().size)
            assertEquals((1..count).map { it + 5_000 } + 1L, threads())
            assertEquals(1, world.sorted)
        }

    @Test
    fun `a picture message whose part cannot be read is not taken on trust`() =
        runBlocking<Unit> {
            fun picture(
                thread: Long,
                hash: String?,
            ) = storedMms(id = 1, parts = listOf(filePart(0, hash, byteLength = 9))).inThread(thread)
            world.store.add(picture(1, "made-up-hash"))
            world.import.run()
            world.store.replace(picture(1, null).ref, picture(4, null))

            world.pass.run()
            assertEquals(listOf<Long?>(1), threads())

            world.store.replace(picture(1, null).ref, picture(4, "made-up-hash"))
            world.pass.run()
            assertEquals(listOf<Long?>(4), threads())
        }

    @Test
    fun `a page read before the thread changed does not put the old one back`() =
        runBlocking<Unit> {
            imported(1)
            val early = world.stored(ref(1))
            world.store.replace(ref(1), sms(1, 6))
            world.pass.run()

            world.writer.write(early, Origin.REBUILD)

            assertEquals(listOf<Long?>(6), threads())
        }
}
