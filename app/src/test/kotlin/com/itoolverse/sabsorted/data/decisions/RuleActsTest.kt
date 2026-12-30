// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import app.cash.turbine.test
import com.itoolverse.sabsorted.data.fake.copy
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.SpamRule
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val CODE_TEXT = "482915 is your made-up OTP for login. Do not share it with anyone."

class RuleActsTest {
    @get:Rule val world = DecisionWorld()

    private val repo get() = world.repo

    private fun sms(
        id: Long,
        from: String = phoneSender(1),
    ) = storedSms(id = id, address = from, body = "Made-up test message $id.")

    private suspend fun ready() {
        world.seed()
        world.catchUp.run()
    }

    private suspend fun chatOf(ref: MessageRef) = world.rowOf(ref).chatKey

    private suspend fun keyOf(ref: MessageRef) = checkNotNull(world.rowOf(ref).senderKey)

    private suspend fun liveSenderRules() =
        world.user
            .dao()
            .spamRules()
            .filter { it.ruleType == SpamRuleType.SENDER && it.removedAt == null }

    private suspend fun live(list: SenderList) =
        world.user
            .dao()
            .senderRules()
            .filter { it.list == list && it.removedAt == null }
            .map { it.senderKey }

    @Test
    fun blockingANumberLeavesAForeignOneWithTheSameLastDigitsShown() =
        runBlocking {
            ready()
            val blocked = world.receive(sms(1))
            val foreign = world.receive(sms(2, "+44" + phoneSender(1).takeLast(10)))

            repo.setOnList(keyOf(blocked), SenderList.BLOCKED, true)

            assertEquals(MessagePlace.BLOCKED, world.placeOf(blocked))
            assertEquals(MessagePlace.INBOX, world.placeOf(foreign))
            repo.setOnList(keyOf(blocked), SenderList.BLOCKED, false)
            assertEquals(MessagePlace.INBOX, world.placeOf(blocked))
        }

    @Test
    fun blockingRemovesTrustAndUndoGivesItBack() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1, foreignSender(1)))
            val key = keyOf(ref)
            repo.setOnList(key, SenderList.TRUSTED, true)

            val blocked = repo.setOnList(key, SenderList.BLOCKED, true)

            assertTrue(live(SenderList.TRUSTED).isEmpty())
            assertEquals(MessagePlace.BLOCKED, world.placeOf(ref))
            repo.undo(checkNotNull(blocked.undo))
            assertTrue(live(SenderList.TRUSTED) == listOf(key))
            assertTrue(live(SenderList.BLOCKED).isEmpty())
            assertEquals(MessagePlace.INBOX, world.placeOf(ref))
            repo.setOnList(key, SenderList.BLOCKED, true)
            repo.setOnList(key, SenderList.TRUSTED, true)
            assertTrue(live(SenderList.BLOCKED).isEmpty())
        }

    @Test
    fun anEmptySenderCannotBeListed() =
        runBlocking {
            ready()

            assertEquals(DecisionOutcome.NO_SENDER, repo.setOnList("", SenderList.BLOCKED, true).outcome)
        }

    private fun codePicture(text: String?) =
        storedMms(
            id = 6,
            parties = listOf(Party(PartyRole.FROM, phoneSender(1))),
            parts = listOf(StoredPart(0, "text/plain", text, if (text == null) 0 else 50, null)),
        )

    @Test
    fun aMessageWhoseTextCannotBeReadIsNotMarkedWithItsChat() =
        runBlocking {
            ready()
            val plain = world.receive(sms(1))
            val whole = codePicture(CODE_TEXT)
            val code = world.receive(whole, codeProtected = true)
            val never = world.receive(codePicture(CODE_TEXT).copy(ref = MessageRef(MessageKind.MMS, 7)))
            world.store.replace(code, codePicture(null))
            world.store.replace(never, codePicture(null).copy(ref = never))

            repo.markSpam(chatOf(plain))

            assertNull(world.noteAt(code))
            assertNull(world.noteAt(never))
        }

    @Test
    fun aRowSortedBeforeTheTextCouldBeReadDoesNotSayThereIsNoCode() =
        runBlocking {
            ready()
            val plain = world.receive(sms(1))
            val code = world.receive(codePicture(null))
            world.store.replace(code, codePicture(CODE_TEXT))

            repo.markSpam(chatOf(plain))

            assertNull(world.noteAt(code))
        }

    @Test
    fun markingAChatMarksWhatHoldsNoCodeAndMakesASenderRule() =
        runBlocking {
            ready()
            val plain = world.receive(sms(1))
            val code = world.receive(sms(2), codeProtected = true)
            val sent = world.receive(storedSms(id = 3, address = phoneSender(1), box = MessageBox.SENT))
            val unread = world.store.add(sms(4))

            val marked = repo.markSpam(chatOf(plain))

            assertEquals(MessagePlace.SPAM, world.placeOf(plain))
            assertEquals(MessagePlace.INBOX, world.placeOf(code))
            assertEquals(MessagePlace.INBOX, world.placeOf(sent))
            assertNull(world.noteAt(code))
            assertNull(world.noteAt(sent))
            assertNotNull(world.noteAt(unread)?.markedSpamAt)
            assertEquals(keyOf(plain), liveSenderRules().single().value)
            val later = world.arrive(sms(5))
            assertEquals(MessagePlace.SPAM, world.placeOf(later))

            repo.undo(checkNotNull(marked.undo))

            assertTrue(liveSenderRules().isEmpty())
            assertNull(world.noteAt(plain)?.markedSpamAt)
            assertEquals(MessagePlace.INBOX, world.placeOf(plain))
            assertEquals(MessagePlace.INBOX, world.placeOf(later))
        }

    @Test
    fun undoOfAnEarlierMarkLeavesTheRuleThatALaterOneRelies() =
        runBlocking {
            ready()
            val first = world.receive(sms(1))
            val marked = repo.markSpam(chatOf(first))
            world.receive(sms(2))
            repo.markSpam(chatOf(first))

            repo.undo(checkNotNull(marked.undo))

            assertEquals(1, liveSenderRules().size)
        }

    @Test
    fun undoOfAnEarlierMarkLeavesTheMarksThatALaterOneAskedFor() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            val marked = repo.markSpam(chatOf(ref))
            repo.markSpam(chatOf(ref))

            repo.undo(checkNotNull(marked.undo))

            assertNotNull(world.noteAt(ref)?.markedSpamAt)
            assertEquals(MessagePlace.SPAM, world.placeOf(ref))
        }

    @Test
    fun aMessageWithACodeAndNoRowIsNotMarked() =
        runBlocking {
            ready()
            val plain = world.receive(sms(1))
            val body = "482915 is your OTP. Do not share it."
            val code = world.store.add(storedSms(id = 2, address = phoneSender(1), body = body))

            repo.markSpam(chatOf(plain))

            assertNull(world.noteAt(code))
        }

    @Test
    fun notSpamThenUndoGivesBackRuleMarkAndList() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1), scamFinding = SpamFinding.PRIZE)
            repo.markSpam(chatOf(ref))
            val markedAt = world.noteAt(ref)?.markedSpamAt

            val notSpam = repo.notSpam(listOf(world.handle(ref)))

            assertEquals(MessagePlace.INBOX, world.placeOf(ref))
            assertEquals("", world.rowOf(ref).warnings)
            assertNull(world.noteAt(ref)?.markedSpamAt)
            assertTrue(liveSenderRules().isEmpty())
            assertTrue(live(SenderList.NOT_SPAM) == listOf(keyOf(ref)))

            repo.undo(checkNotNull(notSpam.undo))

            assertEquals(markedAt, world.noteAt(ref)?.markedSpamAt)
            assertNull(world.noteAt(ref)?.notSpamAt)
            assertEquals(1, liveSenderRules().size)
            assertTrue(live(SenderList.NOT_SPAM).isEmpty())
            assertEquals(MessagePlace.SPAM, world.placeOf(ref))
            assertEquals(warningsText(setOf(Warning.POSSIBLE_SCAM)), world.rowOf(ref).warnings)
        }

    @Test
    fun theLaterChoiceWinsAlsoWhenTheClockGoesBack() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1), wordRuleIds = "1,")
            repo.addWordRule(listOf("made"))
            world.catchUp.run()
            world.phone.now -= 100_000

            repo.notSpam(listOf(world.handle(ref)))

            assertEquals(MessagePlace.INBOX, world.placeOf(ref))
            world.phone.now -= 100_000
            repo.markSpam(chatOf(ref))
            assertEquals(MessagePlace.SPAM, world.placeOf(ref))
        }

    @Test
    fun trustingThenNotTrustingLetsTheSpamRuleActAgain() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            repo.markSpam(chatOf(ref))
            val later = world.arrive(sms(2))

            repo.setOnList(keyOf(ref), SenderList.TRUSTED, true)
            assertEquals(MessagePlace.INBOX, world.placeOf(later))
            repo.setOnList(keyOf(ref), SenderList.TRUSTED, false)

            assertEquals(MessagePlace.SPAM, world.placeOf(later))
        }

    @Test
    fun aWordRuleIsStoredOnceWithoutWhatCannotBeRead() =
        runBlocking {
            ready()

            val added = repo.addWordRule(listOf(" made up ", "!!!", "two\nlines", "made up", ""))

            val rule =
                world.user
                    .dao()
                    .spamRules()
                    .single()
            assertEquals("made up\ntwo lines", rule.value)
            assertEquals(1, world.wordRulesAdded)
            repo.undo(checkNotNull(added.undo))
            assertNotNull(
                world.user
                    .dao()
                    .spamRules()
                    .single()
                    .removedAt,
            )
            world.phone.now += 10
            repo.addWordRule(listOf("made up", "two lines"))
            val again =
                world.user
                    .dao()
                    .spamRules()
                    .single()
            world.phone.now += 10
            assertNull(repo.addWordRule(listOf("made up", "two lines")).undo)
            assertEquals(
                again.createdAt,
                world.user
                    .dao()
                    .spamRules()
                    .single()
                    .createdAt,
            )
            assertEquals(2, world.wordRulesAdded)
        }

    @Test
    fun wordsThatCannotBeReadMakeNoRule() =
        runBlocking {
            ready()

            val added = repo.addWordRule(listOf("...", " "))

            assertNull(added.undo)
            assertTrue(
                world.user
                    .dao()
                    .spamRules()
                    .isEmpty(),
            )
            assertEquals(0, world.wordRulesAdded)
        }

    @Test
    fun aRemovedRuleThatUndoBringsBackAsksForSortingAgain() =
        runBlocking {
            ready()
            repo.addWordRule(listOf("made"))
            val removed =
                repo.removeSpamRule(
                    repo
                        .spamRules()
                        .filterNotNull()
                        .first()
                        .single(),
                )

            repo.undo(checkNotNull(removed.undo))

            assertNull(
                world.user
                    .dao()
                    .spamRules()
                    .single()
                    .removedAt,
            )
            assertEquals(2, world.wordRulesAdded)
            val absent = repo.removeSpamRule(SpamRule(999, null, listOf("made"), 0))
            assertEquals(DecisionOutcome.MESSAGE_CHANGED, absent.outcome)
            assertNull(absent.undo)
        }

    @Test
    fun pinningThenMutingKeepsBoth() =
        runBlocking {
            ready()

            val pinned = repo.setPinned("chat", true)
            repo.setGroupMuted("chat", true)

            val row =
                world.user
                    .dao()
                    .chatDecisions(listOf("chat"))
                    .single()
            assertNotNull(row.pinnedAt)
            assertNotNull(row.mutedAt)
            repo.undo(checkNotNull(pinned.undo))
            val after =
                world.user
                    .dao()
                    .chatDecisions(listOf("chat"))
                    .single()
            assertNull(after.pinnedAt)
            assertNotNull(after.mutedAt)
        }

    @Test
    fun theRulesAndListsInForceAreOffered() =
        runBlocking {
            ready()
            repo.addWordRule(listOf("made", "up"))
            repo.setOnList("sender-a", SenderList.BLOCKED, true)

            repo.spamRules().test {
                val rule = checkNotNull(awaitItem()).single()
                assertNull(rule.senderKey)
                assertTrue(rule.words == listOf("made", "up"))
                cancelAndIgnoreRemainingEvents()
            }
            repo.listed(SenderList.BLOCKED).test {
                assertTrue(awaitItem() == listOf("sender-a"))
                cancelAndIgnoreRemainingEvents()
            }
        }
}
