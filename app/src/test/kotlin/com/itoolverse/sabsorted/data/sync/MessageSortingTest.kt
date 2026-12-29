// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.decisions.snapshot
import com.itoolverse.sabsorted.data.derived.ValueName
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val CODE_TEXT = "482915 is your OTP to sign in. Do not share it."

class MessageSortingTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun sort(vararg messages: StoredMessage) =
        world.sorting.sort(messages.toList(), world.user.snapshot(false), emptyMap())

    private suspend fun rule(vararg words: String) {
        world.decisions.addWordRule(words.toList())
    }

    @Test
    fun `every word rule that catches a message is noted and no other`() =
        runBlocking<Unit> {
            rule("lottery")
            rule("made-up prize")
            rule("never there")
            val message = storedSms(body = "A lottery made-up prize for you.")

            val one = sort(message).single()

            assertEquals("1,2,", one.facts.wordRuleIds)
            assertEquals(3L, one.facts.rulesSeq)
        }

    @Test
    fun `a message the person sent is People with no reason and is not given to the sorter`() =
        runBlocking<Unit> {
            rule("lottery")
            val one = sort(storedSms(body = "lottery $CODE_TEXT", box = MessageBox.SENT)).single()

            assertEquals(Category.PEOPLE, one.facts.ruleCategory)
            assertNull(one.facts.ruleReason)
            assertEquals("", one.facts.wordRuleIds)
            assertEquals(0, world.sorted)
        }

    @Test
    fun `a failure on one message gives General and the others are sorted`() =
        runBlocking<Unit> {
            world.beforeSort = { check("breaks" !in it.body) { "made-up failure" } }
            val result =
                sort(
                    storedSms(id = 1, body = "breaks the sorter"),
                    storedSms(id = 2, body = CODE_TEXT),
                )

            assertEquals(Category.GENERAL, result[0].facts.ruleCategory)
            assertEquals(Reason.SORTING_FAILED, result[0].facts.ruleReason)
            assertEquals(false, result[0].facts.codeProtected)
            assertTrue(result[0].search!!.body.contains("breaks"))
            assertEquals(Category.OTP, result[1].facts.ruleCategory)
        }

    @Test
    fun `a failed message with a code stays protected`() =
        runBlocking<Unit> {
            world.beforeSort = { error("made-up failure") }

            assertTrue(sort(storedSms(body = CODE_TEXT)).single().facts.codeProtected)
        }

    @Test
    fun `a contact and someone written to are found by the last 10 digits`() =
        runBlocking<Unit> {
            val number = phoneSender(7)
            world.phone.contacts = listOf(Contact("0" + number.takeLast(10), "Made-up Name"))
            world.store.add(storedSms(id = 90, address = number.takeLast(10), box = MessageBox.SENT))

            sort(storedSms(address = number), storedSms(id = 2, address = phoneSender(8)))

            assertEquals(Known.YES, world.facts[0].nearContact)
            assertEquals(Known.YES, world.facts[0].wroteTo)
            assertEquals(Known.NO, world.facts[1].nearContact)
            assertEquals(Known.NO, world.facts[1].wroteTo)
        }

    @Test
    fun `what cannot be read about a sender is not known`() =
        runBlocking<Unit> {
            world.phone.contacts = null
            world.store.failNext = 1

            sort(storedSms())

            assertEquals(Known.UNKNOWN, world.facts.single().savedContact)
            assertEquals(Known.UNKNOWN, world.facts.single().nearContact)
            assertEquals(Known.UNKNOWN, world.facts.single().wroteTo)
        }

    @Test
    fun `the values read and the words to search go with a sorted message`() =
        runBlocking<Unit> {
            val number = phoneSender(3)
            world.phone.contacts = listOf(Contact(number, "Made-up Name"))

            val code = sort(storedSms(address = businessSender("DEMOCO", null), body = CODE_TEXT)).single()
            val named = sort(storedSms(address = number)).single()

            assertEquals("482915", code.values!!.single { it.name == ValueName.CODE }.textValue)
            assertTrue("CODE," in code.facts.tags)
            assertTrue(named.search!!.sender.contains("made up name"))
        }

    @Test
    fun `the subject and text of a picture message are sorted and can be searched`() =
        runBlocking<Unit> {
            val message = storedMms(subject = "Garden", parts = listOf(textPart(0, CODE_TEXT)))

            val one = sort(message).single()

            assertTrue(one.facts.codeProtected)
            assertTrue(one.search!!.body.contains("garden"))
        }
}
