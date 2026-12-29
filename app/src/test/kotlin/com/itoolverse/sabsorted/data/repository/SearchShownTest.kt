// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.KeeperWorld
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth

class SearchShownTest {
    @get:Rule val world = KeeperWorld()

    private fun sms(
        id: Long,
        address: String,
        dateMs: Long = MADE_UP_TIME + id * 60_000L,
    ): StoredMessage =
        storedSms(id = id, address = address, body = "Made-up note $id.", dateMs = dateMs, threadId = id)
            .also { world.store.add(it) }

    @Test
    fun aMessageIsFoundByTheNameOfItsContactAndOfItsBrand() =
        runBlocking {
            sms(1, phoneSender(1))
            // The brand's name stands nowhere in the text or the sender code.
            sms(2, businessSender("HDFCBK", SenderType.TRANSACTIONAL))
            sms(3, phoneSender(2))
            world.phone.contacts = listOf(Contact(phoneSender(1), "Quillon Madeup"))
            world.importAll()

            assertEquals(listOf(1L), world.found("quillon"))
            assertEquals(listOf(1L), world.found("Quillon Mad"))
            assertEquals(listOf(2L), world.found("HDFC Bank"))
            assertEquals(emptyList<Long>(), world.found("brimma"))

            // A contact saved after the messages were read in.
            world.phone.contacts = world.phone.contacts.orEmpty() + Contact(phoneSender(2), "Brimma Madeup")
            world.sync.onAppOpened()
            assertEquals(listOf(3L), world.found("brimma"))

            world.rebuildFromNothing()
            assertEquals(listOf(1L), world.found("quillon"))
            assertEquals(listOf(2L), world.found("HDFC Bank"))
            assertEquals(listOf(3L), world.found("brimma"))
        }

    private fun at(time: String) =
        LocalDateTime
            .parse(time)
            .atZone(world.phone.timeZone)
            .toInstant()
            .toEpochMilli()

    @Test
    fun aCategoryAndAMonthTogetherKeepToTheMonthOfThePhonesTimeZone() =
        runBlocking {
            val money =
                listOf("2026-02-28T23:59:59.999", "2026-03-01T00:00", "2026-03-31T23:59:59.999", "2026-04-01T00:00")
                    .mapIndexed { index, time -> sms(index + 1L, phoneSender(index + 1), at(time)) }
            sms(5, phoneSender(5), at("2026-03-15T12:00"))
            assertEquals(ImportEnd.FINISHED, world.import.run())
            world.phone.now = at("2026-04-10T12:00")
            money.forEach {
                val moved = world.repo.moveTo(world.handle(it), Category.MONEY, false)
                assertEquals(DecisionOutcome.DONE, moved.outcome)
            }
            val march = SearchFilter(month = YearMonth.of(2026, 3))
            val both = march.copy(category = Category.MONEY)

            suspend fun check() {
                assertEquals(listOf(3L, 5L, 2L), world.found("made", march))
                assertEquals(listOf(4L, 3L, 2L, 1L), world.found("made", SearchFilter(category = Category.MONEY)))
                assertEquals(listOf(3L, 2L), world.found("made", both))
            }

            check()
            world.rebuildFromNothing()
            check()
        }
}
