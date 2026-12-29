// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.Died
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.DbInfoRow
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderCorrectionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val MANY = 1_203

class CatchUpTest {
    @get:Rule val world = DecisionWorld()

    private fun sms(
        id: Long,
        from: String = phoneSender(1),
    ) = storedSms(id = id, address = from)

    private fun key(number: String) = "PHONE_NUMBER:$number"

    private suspend fun binNote(
        ref: MessageRef,
        seq: Long,
    ) {
        val row = world.rowOf(ref)
        world.user.dao().insertNote(
            MessageDecisionRow(
                kind = ref.kind,
                providerId = ref.id,
                fingerprint = row.fingerprint,
                exactPrint = row.exactPrint,
                recipe = 1,
                dateMs = row.dateMs,
                binAt = 5,
                changeSeq = seq,
            ),
        )
    }

    private suspend fun block(
        number: String,
        seq: Long,
        removedAt: Long? = null,
    ) = world.user.dao().upsertSenderRule(SenderRuleRow(key(number), SenderList.BLOCKED, 1, removedAt, seq))

    private suspend fun state(name: SyncKey) = world.derived.dao().state(name)

    @Test
    fun aChangeOfEachTableReachesItsRows() =
        runBlocking {
            world.seed()
            // The first run of a new derived.db forgets every rule number.
            world.catchUp.run()
            val binned = world.receive(sms(1, phoneSender(1)))
            val blocked = world.receive(sms(2, phoneSender(2)))
            val moved = world.receive(sms(3, phoneSender(3)))
            val ruled = world.receive(sms(4, phoneSender(4)))
            val worded = world.receive(sms(5, phoneSender(5)), wordRuleIds = "1,")
            val other = world.receive(sms(6, phoneSender(6)))

            val dao = world.user.dao()
            binNote(binned, world.nextChange())
            block(phoneSender(2), world.nextChange())
            val correction = SenderCorrectionRow(key(phoneSender(3)), Category.ORDERS, 1, null, world.nextChange())
            dao.upsertCorrection(correction)
            val bySender = SpamRuleRow(0, SpamRuleType.SENDER, key(phoneSender(4)), 1, null, world.nextChange())
            val words = SpamRuleRow(1, SpamRuleType.WORDS, "made", 1, null, world.nextChange())
            dao.upsertSpamRule(words)
            dao.upsertSpamRule(bySender)
            world.catchUp.run()

            assertEquals(MessagePlace.BIN, world.placeOf(binned))
            assertEquals(MessagePlace.BLOCKED, world.placeOf(blocked))
            assertEquals(Category.ORDERS, world.rowOf(moved).category)
            assertEquals(MessagePlace.SPAM, world.placeOf(ruled))
            assertEquals(MessagePlace.SPAM, world.placeOf(worded))
            assertEquals(MessagePlace.INBOX, world.placeOf(other))
            assertEquals("5", state(SyncKey.APPLIED_CHANGE))
        }

    @Test
    fun removingOneOfTwoWordRulesLeavesAMessageInSpamAndRemovingBothDoesNot() =
        runBlocking {
            world.seed()
            world.catchUp.run()
            val dao = world.user.dao()
            val seq = world.nextChange()
            val first = dao.upsertSpamRule(SpamRuleRow(0, SpamRuleType.WORDS, "made", 1, null, seq))
            val second = dao.upsertSpamRule(SpamRuleRow(0, SpamRuleType.WORDS, "test", 1, null, seq))
            val unrelated = dao.upsertSpamRule(SpamRuleRow(0, SpamRuleType.WORDS, "other", 1, null, seq))
            val ref = world.receive(sms(1), wordRuleIds = "$first,$second,")
            world.catchUp.run()
            world.catchUp.recomputeAll()

            suspend fun remove(
                id: Long,
                value: String,
            ): MessagePlace {
                dao.upsertSpamRule(SpamRuleRow(id, SpamRuleType.WORDS, value, 1, 9, world.nextChange()))
                world.catchUp.run()
                return world.placeOf(ref)
            }

            assertEquals(MessagePlace.SPAM, remove(unrelated, "other"))
            assertEquals(MessagePlace.SPAM, remove(first, "made"))
            assertEquals(MessagePlace.INBOX, remove(second, "test"))
        }

    @Test
    fun recomputeAllGivesEveryRowWhatPlaceSays() =
        runBlocking {
            world.seed()
            val refs =
                listOf(
                    world.receive(sms(1, phoneSender(1))),
                    world.receive(sms(2, phoneSender(2))),
                    world.receive(sms(3, phoneSender(3)), codeProtected = true),
                )
            block(phoneSender(2), world.nextChange())
            binNote(refs[2], world.nextChange())

            world.catchUp.recomputeAll()

            val decisions = world.user.snapshot(anyAbroad = false)
            world.rows().forEach { row ->
                val effect = place(row, world.noteAt(MessageRef(row.kind, row.providerId)), decisions)
                assertEquals(effect.placement, row.placement)
                assertEquals(effect.category, row.category)
                assertEquals(effect.reason, row.reason)
                assertEquals(warningsText(effect.warnings), row.warnings)
            }
            assertEquals(MessagePlace.BIN, world.placeOf(refs[2]))
        }

    private suspend fun manyFromOneSender() {
        world.seed()
        (1..MANY).forEach { world.receive(sms(it.toLong())) }
        world.catchUp.run()
        block(phoneSender(1), world.nextChange())
    }

    private suspend fun blockedRows() = world.rows().count { it.placement == MessagePlace.BLOCKED }

    @Test
    fun oneChangeReachesEveryRowPageByPageAlsoAfterADeathInside() =
        runBlocking {
            manyFromOneSender()
            // Inside the second page of 500.
            world.driver.dieAt = world.driver.steps + 700
            assertTrue(runCatching { world.catchUp.run() }.exceptionOrNull() is Died)

            world.restart()
            assertTrue("some pages were done", blockedRows() in 1 until MANY)
            assertEquals("0", state(SyncKey.APPLIED_CHANGE))
            world.catchUp.run()

            assertEquals(MANY, blockedRows())
            assertEquals("1", state(SyncKey.APPLIED_CHANGE))
        }

    private suspend fun threeChanges(): List<MessageRef> {
        val refs = (1..3).map { world.receive(sms(it.toLong(), phoneSender(it))) }
        binNote(refs[0], world.nextChange())
        block(phoneSender(2), world.nextChange())
        val words = SpamRuleRow(0, SpamRuleType.SENDER, key(phoneSender(3)), 1, null, world.nextChange())
        world.user.dao().upsertSpamRule(words)
        return refs
    }

    private val expected = listOf(MessagePlace.BIN, MessagePlace.BLOCKED, MessagePlace.SPAM)

    @Test
    fun aDeathAtAnyStepOfACatchUpEndsInTheSameState() =
        runBlocking {
            var n = 1
            do {
                world.startOver()
                val refs = threeChanges()
                world.driver.dieAt = world.driver.steps + n
                val death = runCatching { world.catchUp.run() }.exceptionOrNull()
                val died = world.driver.died
                assertTrue("only the death asked for, at $n", death == null || death is Died)

                world.restart()
                world.catchUp.run()

                assertEquals("at step $n", expected, refs.map { world.placeOf(it) })
                assertEquals("at step $n", "3", state(SyncKey.APPLIED_CHANGE))
                assertEquals("made-up-generation", state(SyncKey.GENERATION_ID))
                n++
            } while (died)
            assertTrue("the steps were walked", n > 10)
        }

    @Test
    fun aNewUserDatabaseIsAppliedFromItsFirstNumber() =
        runBlocking {
            world.seed("old", lastChange = 40)
            val caught = world.receive(sms(1), wordRuleIds = "3,")
            world.derived.dao().putState(SyncKey.APPLIED_CHANGE, "40")
            world.derived.dao().putState(SyncKey.GENERATION_ID, "old")
            world.derived.dao().putState(SyncKey.IMPORT_FINISHED, "true")

            world.seed("new")
            binNote(caught, world.nextChange())
            world.catchUp.run()

            assertEquals(MessagePlace.BIN, world.placeOf(caught))
            assertEquals("", world.rowOf(caught).wordRuleIds)
            assertEquals("1", state(SyncKey.APPLIED_CHANGE))
            assertEquals("new", state(SyncKey.GENERATION_ID))
            assertEquals(
                world.phone.now,
                world.user
                    .dao()
                    .info()
                    ?.importedAt,
            )
        }

    @Test
    fun anUnfinishedImportIsNotRecordedAsDone() =
        runBlocking {
            world.seed()

            world.catchUp.run()

            assertNull(
                world.user
                    .dao()
                    .info()
                    ?.importedAt,
            )
        }

    @Test
    fun aDeathAtAnyStepOfANewGenerationEndsInTheSameState() =
        runBlocking {
            var n = 1
            do {
                world.startOver()
                val ref = world.receive(sms(1), wordRuleIds = "3,")
                world.derived.dao().putState(SyncKey.APPLIED_CHANGE, "40")
                world.derived.dao().putState(SyncKey.GENERATION_ID, "old")
                world.derived.dao().putState(SyncKey.IMPORT_FINISHED, "true")
                binNote(ref, world.nextChange())
                world.driver.dieAt = world.driver.steps + n
                runCatching { world.catchUp.run() }
                val died = world.driver.died

                world.restart()
                world.catchUp.run()

                assertEquals("at step $n", MessagePlace.BIN, world.placeOf(ref))
                assertEquals("at step $n", "1", state(SyncKey.APPLIED_CHANGE))
                assertEquals("at step $n", "made-up-generation", state(SyncKey.GENERATION_ID))
                assertEquals(
                    "at step $n",
                    world.phone.now,
                    world.user
                        .dao()
                        .info()
                        ?.importedAt,
                )
                n++
            } while (died)
        }

    @Test
    fun aForeignSimPlacesEveryRowAgain() =
        runBlocking {
            world.seed()
            val ref = world.receive(sms(1, "5550000001"))
            val full = world.receive(sms(2, foreignSender(1)))
            val assumedKey = checkNotNull(world.rowOf(ref).senderKey)
            assertTrue("the key is assumed", world.rowOf(ref).keyAssumed)
            world.user.dao().upsertSenderRule(
                SenderRuleRow(assumedKey, SenderList.BLOCKED, 1, null, world.nextChange()),
            )
            block(foreignSender(1), world.nextChange())
            world.catchUp.run()
            assertEquals(MessagePlace.BLOCKED, world.placeOf(ref))

            world.phone.countries = mapOf(1 to "GB")
            world.catchUp.run()

            assertEquals(MessagePlace.INBOX, world.placeOf(ref))
            assertEquals(MessagePlace.BLOCKED, world.placeOf(full))
            assertEquals("true", state(SyncKey.ANY_ABROAD))
        }

    @Test
    fun withoutItsInformationRowNothingIsPlaced() =
        runBlocking {
            val ref = world.receive(sms(1))

            world.catchUp.run()

            assertNull(state(SyncKey.GENERATION_ID))
            assertEquals(MessagePlace.INBOX, world.placeOf(ref))
        }
}
