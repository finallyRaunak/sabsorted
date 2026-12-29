// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.KeeperWorld
import com.itoolverse.sabsorted.data.derived.ValueName
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.time.LocalDateTime

private const val TEXT =
    "Rs 250.00 debited from A/c XX1234 on 16-11-25 to MADEUP STORE. Your next bill is due on 20-12-25."

class StoredDatesTest {
    @get:Rule val world = KeeperWorld()

    @Test
    fun theDateInTheTextAndTheDayTheMessageArrivedAreBothStored() =
        runBlocking {
            val arrived =
                LocalDateTime
                    .parse("2025-12-12T09:30")
                    .atZone(world.phone.timeZone)
                    .toInstant()
                    .toEpochMilli()
            val sender = businessSender("DEMOCO", SenderType.TRANSACTIONAL)
            world.store.add(storedSms(address = sender, body = TEXT, dateMs = arrived, threadId = 1))

            assertEquals(ImportEnd.FINISHED, world.import.run())

            val row = world.rows().single()
            val values =
                checkNotNull(world.keeper.derived { it.dao().values(listOf(row.rowId)) })
                    .associateBy { it.name }
            assertEquals("2025-11-16", values[ValueName.TRANSACTION_DATE]?.textValue)
            assertEquals(1L, values[ValueName.TRANSACTION_DATE_STATED]?.numberValue)
            assertEquals(arrived, row.dateMs)
            assertEquals(arrived, row.listDateMs)
            val shown =
                world.lists
                    .chats(MessagePlace.INBOX)
                    .next(1)
                    .single()
            assertEquals(arrived, shown.newest.listDateMs)
        }
}
