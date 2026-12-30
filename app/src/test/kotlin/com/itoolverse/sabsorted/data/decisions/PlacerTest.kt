// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderCorrectionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.Warning
import org.junit.Assert.assertEquals
import org.junit.Test

private const val SENDER = "sender-a"
private const val ARRIVED = 1_000L

class PlacerTest {
    @Suppress("LongParameterList") // One for each thing a test varies.
    private fun row(
        senderKey: String? = SENDER,
        keyAssumed: Boolean = false,
        box: MessageBox = MessageBox.INBOX,
        codeProtected: Boolean = false,
        ruleCategory: Category? = Category.GENERAL,
        wordRuleIds: String = "",
        ruleWarnings: String = "",
        scamFinding: SpamFinding? = null,
        dateMs: Long = ARRIVED,
        heldSeq: Long = 0,
    ) = MessageRow(
        rowId = 1,
        kind = MessageKind.SMS,
        providerId = 1,
        fingerprint = "print",
        exactPrint = "exact",
        recipe = 1,
        chatKey = "chat",
        partyMark = null,
        senderKey = senderKey,
        keyAssumed = keyAssumed,
        dateMs = dateMs,
        listDateMs = dateMs,
        box = box,
        isRead = false,
        simSubId = null,
        threadId = null,
        senderKind = null,
        messageType = null,
        senderCheck = null,
        brandId = null,
        ruleCategory = ruleCategory,
        ruleReason = Reason.NOTHING_MATCHED,
        ruleWarnings = ruleWarnings,
        scamFinding = scamFinding,
        codeProtected = codeProtected,
        codeAlerted = false,
        wordRuleIds = wordRuleIds,
        rulesSeq = 0,
        heldSeq = heldSeq,
        ruleVersion = 1,
        sortedAt = null,
        tags = "",
        category = ruleCategory,
        reason = null,
        placement = MessagePlace.INBOX,
        warnings = "",
    )

    @Suppress("LongParameterList") // One for each thing a test varies.
    private fun note(
        exactPrint: String = "exact",
        binAt: Long? = null,
        archivedAt: Long? = null,
        markedSpamAt: Long? = null,
        notSpamAt: Long? = null,
        corrected: Category? = null,
    ) = MessageDecisionRow(
        kind = MessageKind.SMS,
        providerId = 1,
        fingerprint = "print",
        exactPrint = exactPrint,
        recipe = 1,
        dateMs = ARRIVED,
        binAt = binAt,
        archivedAt = archivedAt,
        markedSpamAt = markedSpamAt,
        notSpamAt = notSpamAt,
        correctedCategory = corrected,
        changeSeq = 1,
    )

    @Suppress("LongParameterList") // One for each thing a test varies.
    private fun decisions(
        senders: List<SenderRuleRow> = emptyList(),
        corrections: List<SenderCorrectionRow> = emptyList(),
        spam: List<SpamRuleRow> = emptyList(),
        derivedLostAt: Long? = null,
        anyAbroad: Boolean = false,
    ) = DecisionSnapshot(1, senders, corrections, spam, derivedLostAt, anyAbroad)

    private fun listed(
        list: SenderList,
        removedAt: Long? = null,
    ) = SenderRuleRow(SENDER, list, 1, removedAt, 1)

    private fun senderRule(
        createdAt: Long = 10,
        removedAt: Long? = null,
    ) = SpamRuleRow(1, SpamRuleType.SENDER, SENDER, createdAt, removedAt, 1)

    private fun wordRule(
        id: Long = 7,
        createdAt: Long = 10,
        removedAt: Long? = null,
    ) = SpamRuleRow(id, SpamRuleType.WORDS, "made up words", createdAt, removedAt, 1)

    private fun correction(
        category: Category,
        createdAt: Long,
        removedAt: Long? = null,
    ) = SenderCorrectionRow(SENDER, category, createdAt, removedAt, 1)

    private fun placeOf(
        row: MessageRow = row(),
        note: MessageDecisionRow? = null,
        decisions: DecisionSnapshot = decisions(),
    ) = place(row, note, decisions).let { it.placement to it.reason }

    private val inbox = MessagePlace.INBOX to Reason.NOTHING_MATCHED

    @Test
    fun withoutADecisionAMessageIsInTheInboxAsTheRulesSaid() {
        val effect = place(row(), null, decisions())

        assertEquals(inbox, effect.placement to effect.reason)
        assertEquals(Category.GENERAL, effect.category)
    }

    @Test
    fun theBinComesBeforeEverything() {
        val blocked = decisions(senders = listOf(listed(SenderList.BLOCKED)))

        assertEquals(MessagePlace.BIN, placeOf(note = note(binAt = 5), decisions = blocked).first)
    }

    @Test
    fun aNoteOfAnotherMessageCountsForNothing() {
        val other = note(exactPrint = "other", binAt = 5, markedSpamAt = 5, corrected = Category.MONEY)

        val effect = place(row(), other, decisions())

        assertEquals(inbox, effect.placement to effect.reason)
        assertEquals(Category.GENERAL, effect.category)
    }

    @Test
    fun aBlockedSenderIsBlockedAlsoWithACode() {
        val blocked = decisions(senders = listOf(listed(SenderList.BLOCKED)))
        val expected = MessagePlace.BLOCKED to Reason.USER_BLOCKED_SENDER

        assertEquals(expected, placeOf(row(codeProtected = true), decisions = blocked))
        assertEquals(inbox, placeOf(decisions = decisions(senders = listOf(listed(SenderList.BLOCKED, removedAt = 2)))))
    }

    @Test
    fun aBlockDoesNotActOnASentMessageOrOneWithoutASender() {
        val blocked = decisions(senders = listOf(listed(SenderList.BLOCKED)))

        assertEquals(MessagePlace.INBOX, placeOf(row(box = MessageBox.SENT), decisions = blocked).first)
        assertEquals(MessagePlace.BLOCKED, placeOf(row(box = MessageBox.UNKNOWN), decisions = blocked).first)
        assertEquals(MessagePlace.INBOX, placeOf(row(senderKey = null), decisions = blocked).first)
    }

    @Test
    fun aBlockDoesNotActOnAnAssumedKeyWithAForeignSim() {
        val blocked = listOf(listed(SenderList.BLOCKED))
        val assumed = row(keyAssumed = true)

        assertEquals(MessagePlace.BLOCKED, placeOf(assumed, decisions = decisions(senders = blocked)).first)
        assertEquals(inbox, placeOf(assumed, decisions = decisions(senders = blocked, anyAbroad = true)))
    }

    @Test
    fun aMarkASenderRuleAndAWordRuleEachMoveToSpam() {
        val byRule = MessagePlace.SPAM to Reason.USER_SPAM_RULE

        assertEquals(MessagePlace.SPAM to Reason.USER_MARKED_SPAM, placeOf(note = note(markedSpamAt = 5)))
        assertEquals(byRule, placeOf(decisions = decisions(spam = listOf(senderRule()))))
        assertEquals(byRule, placeOf(row(wordRuleIds = "7,"), decisions = decisions(spam = listOf(wordRule()))))
    }

    @Test
    fun aWordRuleCountsOnlyWhileItIsInForceAndSortingFoundIt() {
        val caught = row(wordRuleIds = "7,")

        assertEquals(inbox, placeOf(caught, decisions = decisions(spam = listOf(wordRule(removedAt = 20)))))
        assertEquals(inbox, placeOf(row(wordRuleIds = "17,"), decisions = decisions(spam = listOf(wordRule()))))
        assertEquals(inbox, placeOf(decisions = decisions(spam = listOf(senderRule(removedAt = 20)))))
    }

    @Test
    fun aMessageWithACodeOrNotYetSortedIsNeverSpam() {
        val spam = decisions(spam = listOf(senderRule(), wordRule()))
        val mark = note(markedSpamAt = 5)

        val code = place(row(codeProtected = true, wordRuleIds = "7,"), mark, spam)
        val unsorted = place(row(ruleCategory = null, wordRuleIds = "7,"), mark, spam)

        assertEquals(MessagePlace.INBOX, code.placement)
        assertEquals(MessagePlace.INBOX, unsorted.placement)
    }

    @Test
    fun trustStopsRulesButNotTheMark() {
        val trusted = listOf(listed(SenderList.TRUSTED))
        val spam = listOf(senderRule(), wordRule())
        val caught = row(wordRuleIds = "7,")

        assertEquals(
            MessagePlace.INBOX to Reason.USER_TRUSTED_SENDER,
            placeOf(caught, decisions = decisions(senders = trusted, spam = spam)),
        )
        assertEquals(
            MessagePlace.SPAM to Reason.USER_MARKED_SPAM,
            placeOf(note = note(markedSpamAt = 5), decisions = decisions(senders = trusted)),
        )
    }

    @Test
    fun aSenderRuleDoesNotActOnAnAssumedKeyWithAForeignSimButTheMarkAndAWordRuleDo() {
        val assumed = row(keyAssumed = true, wordRuleIds = "7,")
        val byRule = MessagePlace.SPAM to Reason.USER_SPAM_RULE

        assertEquals(inbox, placeOf(assumed, decisions = decisions(spam = listOf(senderRule()), anyAbroad = true)))
        assertEquals(byRule, placeOf(assumed, decisions = decisions(spam = listOf(senderRule()))))
        assertEquals(byRule, placeOf(assumed, decisions = decisions(spam = listOf(wordRule()), anyAbroad = true)))
        assertEquals(
            MessagePlace.SPAM,
            placeOf(assumed, note(markedSpamAt = 5), decisions(anyAbroad = true)).first,
        )
    }

    @Test
    fun rulesMadeBeforeDerivedDataWasLostLeaveOlderMessagesAlone() {
        val old = listOf(senderRule(createdAt = 10))
        val lost = decisions(spam = old, derivedLostAt = ARRIVED + 1)

        assertEquals(inbox, placeOf(decisions = lost))
        assertEquals(inbox, placeOf(decisions = decisions(spam = old, derivedLostAt = ARRIVED + 1)))
        assertEquals(MessagePlace.SPAM, placeOf(row(dateMs = ARRIVED + 1), decisions = lost).first)
        val newer = decisions(spam = listOf(senderRule(createdAt = ARRIVED + 2)), derivedLostAt = ARRIVED + 1)
        assertEquals(MessagePlace.SPAM, placeOf(decisions = newer).first)
        val atTheLoss = decisions(spam = listOf(senderRule(createdAt = ARRIVED + 1)), derivedLostAt = ARRIVED + 1)
        assertEquals(inbox, placeOf(decisions = atTheLoss))
        assertEquals(MessagePlace.SPAM, placeOf(note = note(markedSpamAt = 5), decisions = lost).first)
    }

    @Test
    fun notSpamCancelsWhatIsOlderThanIt() {
        val spam = decisions(spam = listOf(senderRule(createdAt = 10)))
        val held = MessagePlace.INBOX to Reason.USER_NOT_SPAM

        assertEquals(held, placeOf(note = note(markedSpamAt = 5, notSpamAt = 11), decisions = spam))
        assertEquals(
            MessagePlace.SPAM to Reason.USER_SPAM_RULE,
            placeOf(note = note(markedSpamAt = 5, notSpamAt = 9), decisions = spam),
        )
        assertEquals(
            MessagePlace.SPAM to Reason.USER_MARKED_SPAM,
            placeOf(note = note(markedSpamAt = 12, notSpamAt = 11), decisions = spam),
        )
        assertEquals(held, placeOf(note = note(markedSpamAt = 11, notSpamAt = 11)))
        assertEquals(inbox, placeOf(note = note(notSpamAt = 11)))
    }

    @Test
    fun anArchiveMarkArchivesWhatNothingElsePlaces() {
        assertEquals(MessagePlace.ARCHIVE, placeOf(note = note(archivedAt = 5)).first)
        assertEquals(MessagePlace.SPAM, placeOf(note = note(archivedAt = 5, markedSpamAt = 5)).first)
    }

    @Test
    fun theCorrectionOfTheMessageBeatsTheOneOfTheSender() {
        val bySender = decisions(corrections = listOf(correction(Category.ORDERS, createdAt = 10)))

        val both = place(row(), note(corrected = Category.MONEY), bySender)
        val sender = place(row(), null, bySender)

        assertEquals(Category.MONEY to Reason.USER_MOVED_MESSAGE, both.category to both.reason)
        assertEquals(Category.ORDERS to Reason.USER_MOVED_SENDER, sender.category to sender.reason)
    }

    @Test
    fun aSenderCorrectionHoldsForWhatArrivedWhileItWasInForce() {
        fun categoryAt(
            dateMs: Long,
            vararg corrections: SenderCorrectionRow,
        ) = place(row(dateMs = dateMs), null, decisions(corrections = corrections.toList())).category

        val first = correction(Category.ORDERS, createdAt = 10, removedAt = 20)
        val second = correction(Category.MONEY, createdAt = 20)

        assertEquals(Category.GENERAL, categoryAt(10, first, second))
        assertEquals(Category.ORDERS, categoryAt(11, first, second))
        assertEquals(Category.ORDERS, categoryAt(19, first, second))
        assertEquals(Category.MONEY, categoryAt(21, first, second))
    }

    @Test
    fun aSenderCorrectionDoesNotActOnAnAssumedKeyWithAForeignSim() {
        val corrections = listOf(correction(Category.ORDERS, createdAt = 10))
        val assumed = row(keyAssumed = true)

        assertEquals(Category.ORDERS, place(assumed, null, decisions(corrections = corrections)).category)
        assertEquals(
            Category.GENERAL,
            place(assumed, null, decisions(corrections = corrections, anyAbroad = true)).category,
        )
    }

    private fun ruleOfChange(changeSeq: Long) = SpamRuleRow(1, SpamRuleType.SENDER, SENDER, 10, null, changeSeq)

    @Test
    fun aHeldRowIsMovedOnlyByASenderRuleChangedSince() {
        fun at(changeSeq: Long) =
            placeOf(row(heldSeq = 5), decisions = decisions(spam = listOf(ruleOfChange(changeSeq))))

        assertEquals(inbox, at(4))
        assertEquals(inbox, at(5))
        assertEquals(MessagePlace.SPAM to Reason.USER_SPAM_RULE, at(6))
    }

    @Test
    fun beingHeldDoesNothingAgainstAMarkABlockOrAWordRule() {
        val held = row(heldSeq = 50, wordRuleIds = "7,")
        val blocked = decisions(senders = listOf(listed(SenderList.BLOCKED)))

        assertEquals(MessagePlace.SPAM, placeOf(held, note(markedSpamAt = 5)).first)
        assertEquals(MessagePlace.SPAM, placeOf(held, decisions = decisions(spam = listOf(wordRule()))).first)
        assertEquals(MessagePlace.BLOCKED, placeOf(held, decisions = blocked).first)
    }

    @Test
    fun aHeldRowStillSaysWhatKeepsTheRuleAway() {
        val spam = listOf(ruleOfChange(1))
        val trusted = decisions(senders = listOf(listed(SenderList.TRUSTED)), spam = spam)

        assertEquals(Reason.USER_TRUSTED_SENDER, placeOf(row(heldSeq = 5), decisions = trusted).second)
        assertEquals(
            Reason.USER_NOT_SPAM,
            placeOf(row(heldSeq = 5), note(notSpamAt = 11), decisions(spam = spam)).second,
        )
    }

    @Test
    fun aRewrittenRowIsPlacedByItsOldHeldNumberAndTakesANewOneUnlessInSpam() {
        val spam = DecisionSnapshot(9, emptyList(), emptyList(), listOf(ruleOfChange(4)), null, false)

        val moved = placeRewritten(row(heldSeq = 99), 3, null, spam)
        val held = placeRewritten(row(), 4, null, spam)

        assertEquals(MessagePlace.SPAM to 3L, moved.effect.placement to moved.heldSeq)
        assertEquals(MessagePlace.INBOX to 9L, held.effect.placement to held.heldSeq)
    }

    @Test
    fun aRewrittenRowIsHeldOnlyWhereItShows() {
        val spam = listOf(ruleOfChange(4))

        fun heldAfter(
            note: MessageDecisionRow?,
            senders: List<SenderRuleRow> = emptyList(),
        ) = placeRewritten(row(), 3, note, DecisionSnapshot(9, senders, emptyList(), spam, null, false))

        val binned = heldAfter(note(binAt = 5))
        val blocked = heldAfter(null, listOf(listed(SenderList.BLOCKED)))
        val archived =
            placeRewritten(
                row(),
                4,
                note(archivedAt = 5),
                DecisionSnapshot(9, emptyList(), emptyList(), spam, null, false),
            )

        assertEquals(MessagePlace.BIN to 3L, binned.effect.placement to binned.heldSeq)
        assertEquals(MessagePlace.BLOCKED to 3L, blocked.effect.placement to blocked.heldSeq)
        assertEquals(MessagePlace.ARCHIVE to 9L, archived.effect.placement to archived.heldSeq)
    }

    @Test
    fun thePossibleScamMarkIsTakenAwayByTrustAndByNotSpam() {
        val row = row(ruleWarnings = "SUSPICIOUS_LINK,POSSIBLE_SCAM,", scamFinding = SpamFinding.PRIZE)
        val both = setOf(Warning.SUSPICIOUS_LINK, Warning.POSSIBLE_SCAM)
        val link = setOf(Warning.SUSPICIOUS_LINK)

        assertEquals(both, place(row, null, decisions()).warnings)
        assertEquals(link, place(row, note(notSpamAt = 5), decisions()).warnings)
        listOf(SenderList.TRUSTED, SenderList.NOT_SPAM).forEach {
            assertEquals(link, place(row, null, decisions(senders = listOf(listed(it)))).warnings)
        }
        assertEquals(both, place(row, null, decisions(senders = listOf(listed(SenderList.MUTED)))).warnings)
        assertEquals(
            both,
            place(row(scamFinding = SpamFinding.PRIZE, ruleWarnings = "SUSPICIOUS_LINK,"), null, decisions()).warnings,
        )
    }
}
