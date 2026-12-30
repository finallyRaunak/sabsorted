// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.fake

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePosition
import com.itoolverse.sabsorted.parser.fixtures.madeUpSms
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FakeMessageStoreTest {
    private val store = FakeMessageStore()

    private fun <T> StoreAnswer<T>.rows(): T = (this as StoreAnswer.Rows<T>).value

    private fun handleOf(message: StoredMessage) = MessageHandle(message.ref, printsOf(message, OwnNumbers()).exact)

    @Test
    fun pagesRunNewestFirstOverBothKindsAndNeverRepeat() =
        runTest {
            store.add(storedSms(id = 1, dateMs = 1_000))
            store.add(storedSms(id = 2, dateMs = 3_000))
            store.add(storedSms(id = 3, dateMs = 3_000))
            store.add(storedMms(id = 3, dateMs = 3_000))
            store.add(storedMms(id = 1, dateMs = 2_000))

            var position = StorePosition()
            val read = mutableListOf<MessageRef>()
            do {
                val page = store.newestFirst(position, 2).rows()
                assertTrue("a page is no longer than asked", page.messages.size <= 2)
                read += page.messages.map { it.ref }
                position = page.next
            } while (!page.isLast)

            val sms = MessageKind.SMS
            val mms = MessageKind.MMS
            assertEquals(
                listOf(sms to 3L, mms to 3L, sms to 2L, mms to 1L, sms to 1L),
                read.map { it.kind to it.id },
            )
            assertEquals(2, store.maxPageAsked)
        }

    @Test
    fun stubsGoByIdAfterTheOneGiven() =
        runTest {
            listOf(5L, 2L, 9L).forEach { store.add(storedSms(id = it)) }
            store.add(storedMms(id = 7))

            val ids = store.stubs(MessageKind.SMS, 2, 500).rows().map { it.ref.id }

            assertEquals(listOf(5L, 9L), ids)
            assertEquals(500, store.maxPageAsked)
            assertEquals(9L, store.highestIds().rows().sms)
            assertEquals(7L, store.highestIds().rows().mms)
            assertEquals(4, store.count().rows())
        }

    @Test
    fun aRemovedHighestIdIsGivenAgain() =
        runTest {
            val first = store.add(madeUpSms())
            store.remove(first)

            val second = store.add(madeUpSms())

            assertEquals(first, second)
        }

    @Test
    fun replacingKeepsTheRefAndReadGivesOnlyWhatExists() =
        runTest {
            val ref = store.add(madeUpSms())
            store.replace(ref, storedSms(id = 99, body = "Another made-up message."))

            val found = store.read(listOf(ref, MessageRef(MessageKind.MMS, ref.id))).rows()

            assertEquals(listOf(ref), found.map { it.ref })
            assertTrue("the new content is there", found.single().body == "Another made-up message.")
        }

    @Test
    fun withoutAccessNothingIsAnsweredAsRows() =
        runTest {
            store.add(madeUpSms())
            store.ready = false

            assertTrue(store.count() === StoreAnswer.NoAccess)
            assertTrue(store.newestFirst(StorePosition(), 10) === StoreAnswer.NoAccess)
            assertEquals(0L, store.insertIncoming(NewSms(phoneSender(1), "Made-up.", MADE_UP_TIME, null, null)))
        }

    @Test
    fun aFailureAskedForHappensThatManyTimes() =
        runTest {
            store.failNext = 2

            assertTrue(store.count() === StoreAnswer.Failed)
            assertEquals(0L, store.insertIncoming(NewSms(null, "Made-up.", MADE_UP_TIME, null, null)))
            assertEquals(0, store.count().rows())
        }

    @Test
    fun theHookRunsBeforeTheAnswerSoThatAccessCanGoInTheMiddle() =
        runTest {
            val calls = mutableListOf<String>()
            store.onCall = {
                calls += it
                store.ready = false
            }

            assertTrue(store.stubs(MessageKind.SMS, 0, 10) === StoreAnswer.NoAccess)
            assertEquals(listOf("stubs"), calls)
        }

    @Test
    fun aReceivedSmsIsSavedUnreadAndCanBeMarkedRead() =
        runTest {
            val id = store.insertIncoming(NewSms(phoneSender(1), "Made-up.", MADE_UP_TIME, null, 2))
            val ref = MessageRef(MessageKind.SMS, id)
            assertFalse(
                store
                    .read(listOf(ref))
                    .rows()
                    .single()
                    .isRead,
            )

            val handle = handleOf(store.read(listOf(ref)).rows().single())
            assertEquals(1, store.setRead(listOf(handle), true, OwnNumbers()).rows())
            assertEquals(0, store.setRead(listOf(handle), true, OwnNumbers()).rows())

            assertTrue(
                store
                    .read(listOf(ref))
                    .rows()
                    .single()
                    .isRead,
            )
        }

    @Test
    fun anotherMessageUnderTheSameIdIsNotMarkedRead() =
        runTest {
            val shown = listOf(storedSms(id = 1), storedSms(id = 2))
            shown.forEach(store::add)
            // Another message has the second id by now, of the same date.
            store.replace(shown[1].ref, storedSms(id = 2, body = "Another made-up message."))

            assertEquals(1, store.setRead(shown.map(::handleOf), true, OwnNumbers()).rows())

            assertEquals(listOf(true, false), store.read(shown.map { it.ref }).rows().map { it.isRead })
        }

    @Test
    fun aMessageThatTookTheIdJustBeforeTheUpdateIsNotMarkedRead() =
        runTest {
            val shown = storedSms(id = 1)
            store.add(shown)
            listOf(
                storedSms(id = 1, dateMs = MADE_UP_TIME + 1),
                storedSms(id = 1, body = "Another made-up message."),
                storedSms(id = 1, address = phoneSender(2)),
            ).forEach { other ->
                store.replace(shown.ref, shown)
                store.beforeMarking = { store.replace(shown.ref, other) }

                assertEquals(0, store.setRead(listOf(handleOf(shown)), true, OwnNumbers()).rows())

                assertFalse(
                    store
                        .read(listOf(shown.ref))
                        .rows()
                        .single()
                        .isRead,
                )
            }
        }

    @Test
    fun whoWasWrittenToLeavesOutSendersAndDrafts() =
        runTest {
            store.add(storedSms(id = 1, address = phoneSender(1)))
            store.add(storedSms(id = 2, address = phoneSender(2), box = MessageBox.SENT))
            store.add(storedSms(id = 3, address = phoneSender(3), box = MessageBox.DRAFT))

            assertTrue(store.writtenTo().rows() == setOf(phoneSender(2)))
        }

    @Test
    fun aChangeIsAnnouncedToACollector() =
        runTest(UnconfinedTestDispatcher()) {
            var seen = false
            val job = launch { store.changes().first().also { seen = true } }

            store.add(madeUpSms())

            job.join()
            assertTrue(seen)
        }
}
