// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A decision on a message without a row has the key that its row gets later (DATA-41). */
class CountryKeysTest {
    @get:Rule val world = KeeperWorld()

    // A number without a country code, on a SIM whose country the person has set to another one.
    private fun localMessage() =
        storedSms(id = 1, address = phoneSender(1).takeLast(10), subId = 1, threadId = 1).also {
            world.phone.countries = mapOf(1 to "IN")
            world.settings.setCountries(mapOf(1 to "GB"))
            world.store.add(it)
        }

    @Test
    fun aChatMarkedAsSpamBeforeItsMessageHasARowStaysSo() =
        runBlocking {
            localMessage()
            val chat =
                world.lists
                    .chats(MessagePlace.INBOX)
                    .next(1)
                    .single()

            assertEquals(DecisionOutcome.DONE, world.repo.markSpam(chat.chatKey).outcome)

            assertEquals(ImportEnd.FINISHED, world.import.run())
            world.catchUp.run()
            assertEquals(chat.chatKey, world.rowOf(1).chatKey)
            assertEquals(MessagePlace.SPAM, world.rowOf(1).placement)
            val rules = checkNotNull(world.keeper.user { it.dao().spamRules() })
            assertEquals(world.rowOf(1).senderKey, rules.single().value)
        }

    @Test
    fun aChoiceForLaterMessagesIsKeptUnderTheKeyOfTheRow() =
        runBlocking {
            val message = localMessage()

            val moved = world.repo.moveTo(world.handle(message), Category.MONEY, true)

            assertEquals(DecisionOutcome.DONE, moved.outcome)
            assertEquals(ImportEnd.FINISHED, world.import.run())
            val corrections = checkNotNull(world.keeper.user { it.dao().corrections() })
            assertEquals(world.rowOf(1).senderKey, corrections.single().senderKey)
        }
}
