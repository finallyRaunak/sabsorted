// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.EarlierPlace
import com.itoolverse.sabsorted.parser.EarlierResult
import com.itoolverse.sabsorted.parser.PersonDecisions
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SenderSpamRule
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.SpamRule
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.WordSpamRule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

private const val SCAM = "Your account will be blocked today. Update here: https://kyc-desk.example/form"
private const val LOAN = "Instant loan in 5 minutes, apply now: https://loan.example"
private const val TALK = "Come to the garden sale on Sunday."
private val EARLY: Instant = Instant.parse("2026-10-01T00:00:00Z")
private val LATE: Instant = Instant.parse("2026-10-02T00:00:00Z")

class PlacementStepsTest {
    private fun words(at: Instant) = WordSpamRule(listOf("garden"), at)

    private fun check(
        result: SortResult,
        placement: Placement,
        reason: Reason,
    ) {
        assertEquals(reason, result.reason)
        assertEquals(placement, result.placement)
    }

    private fun assertMark(
        finding: SpamFinding?,
        result: SortResult,
    ) {
        assertEquals(finding, result.possibleScam)
        assertEquals(finding != null, Warning.POSSIBLE_SCAM in result.warnings)
    }

    private fun decided(
        body: String = TALK,
        decisions: PersonDecisions,
        earlier: EarlierResult? = null,
        facts: SenderFacts = STRANGER,
    ) = sorted(PHONE, body, facts, decisions, earlier)

    private fun rules(vararg rules: SpamRule) = PersonDecisions(spamRules = rules.toList())

    @Test
    fun `step 1 a block beats everything, a code included`() {
        val result =
            decided("482915 is your OTP.", PersonDecisions(blocked = true, trusted = true, markedSpamAt = EARLY))
        check(result, Placement.BLOCKED, Reason.USER_BLOCKED_SENDER)
        assertEquals(Category.OTP, result.category)
    }

    @Test
    fun `step 2 a mark moves a message without a code, trusted or not`() {
        val result = decided(decisions = PersonDecisions(trusted = true, markedSpamAt = EARLY))
        check(result, Placement.SPAM, Reason.USER_MARKED_SPAM)
        assertEquals(Category.PEOPLE, result.category)
    }

    @Test
    fun `a mark, a rule and a pattern never move a code`() {
        val decisions = PersonDecisions(markedSpamAt = EARLY, spamRules = listOf(SenderSpamRule(PHONE, EARLY)))
        for (body in listOf("482915 is your OTP. $SCAM", "OTP for order 4821. $SCAM")) {
            check(decided(body, decisions), Placement.INBOX, result(body))
        }
    }

    private fun result(body: String) = if (body.startsWith("482915")) Reason.OTP_FOUND else Reason.PERSON_NUMBER

    @Test
    fun `not spam after the mark wins, a mark after not spam wins`() {
        val cleared = PersonDecisions(markedSpamAt = EARLY, notSpamAt = LATE)
        check(decided(decisions = cleared), Placement.INBOX, Reason.USER_NOT_SPAM)
        val marked = PersonDecisions(markedSpamAt = LATE, notSpamAt = EARLY)
        check(decided(decisions = marked), Placement.SPAM, Reason.USER_MARKED_SPAM)
    }

    @Test
    fun `not spam and a spam rule are weighed by their times`() {
        val cleared = PersonDecisions(notSpamAt = LATE, spamRules = listOf(words(EARLY)))
        check(decided(decisions = cleared), Placement.INBOX, Reason.USER_NOT_SPAM)
        val ruled = PersonDecisions(notSpamAt = EARLY, spamRules = listOf(words(LATE)))
        check(decided(decisions = ruled), Placement.SPAM, Reason.USER_SPAM_RULE)
    }

    @Test
    fun `not spam is no reason when it held nothing back`() {
        check(decided(decisions = PersonDecisions(notSpamAt = LATE)), Placement.INBOX, Reason.PERSON_NUMBER)
        check(decided(decisions = PersonDecisions(senderNotSpam = true)), Placement.INBOX, Reason.PERSON_NUMBER)
    }

    @Test
    fun `not spam for a sender does not stop the person's rules`() {
        val decisions = PersonDecisions(senderNotSpam = true, spamRules = listOf(words(EARLY)))
        check(decided(decisions = decisions), Placement.SPAM, Reason.USER_SPAM_RULE)
    }

    @Test
    fun `step 4 trust is the reason only when it held something back`() {
        val ruled = PersonDecisions(trusted = true, spamRules = listOf(words(EARLY)))
        check(decided(decisions = ruled), Placement.INBOX, Reason.USER_TRUSTED_SENDER)
        check(decided(decisions = PersonDecisions(trusted = true)), Placement.INBOX, Reason.PERSON_NUMBER)
    }

    @Test
    fun `step 5 a rule comes before a pattern and names its word`() {
        val result = decided(SCAM, rules(WordSpamRule(listOf("nothing", "blocked"), EARLY)))
        check(result, Placement.SPAM, Reason.USER_SPAM_RULE)
        assertEquals("blocked", result.evidence.words)
        check(decided(decisions = rules(SenderSpamRule(PHONE, EARLY))), Placement.SPAM, Reason.USER_SPAM_RULE)
    }

    @Test
    fun `a word rule skips money movements and government senders`() {
        val rule = rules(WordSpamRule(listOf("garden"), EARLY))
        val money = sorted(SERVICE, "Rs 500 debited from a/c XX4821 at Garden Stores.", decisions = rule)
        assertEquals(Placement.INBOX, money.placement)
        assertEquals(Placement.INBOX, sorted(GOVERNMENT, "Garden show in your ward.", decisions = rule).placement)
    }

    @Test
    fun `a match marks a message from an unknown number and leaves it in the inbox`() {
        val matches = listOf(SCAM to SpamFinding.ACCOUNT_THREAT, LOAN to SpamFinding.LOANS_OR_CARDS)
        for ((body, finding) in matches) {
            val result = decided(body, PersonDecisions())
            check(result, Placement.INBOX, Reason.PERSON_NUMBER)
            assertMark(finding, result)
        }
        assertMark(null, sorted(SERVICE, SCAM))
        assertMark(null, decided(SCAM, PersonDecisions(), facts = SenderFacts()))
        assertMark(null, decided(SCAM, PersonDecisions(), facts = CONTACT))
    }

    @Test
    fun `trust, not spam and a code keep the mark away`() {
        val kept =
            listOf(
                PersonDecisions(trusted = true),
                PersonDecisions(notSpamAt = EARLY),
                PersonDecisions(senderNotSpam = true),
            )
        for (decisions in kept) {
            val result = decided(SCAM, decisions)
            check(result, Placement.INBOX, Reason.PERSON_NUMBER)
            assertMark(null, result)
        }
        assertMark(null, decided("482915 is your OTP. $SCAM", PersonDecisions()))
    }

    @Test
    fun `not spam for the message takes the mark away even when a later mark moves it`() {
        val result = decided(SCAM, PersonDecisions(notSpamAt = EARLY, markedSpamAt = LATE))
        check(result, Placement.SPAM, Reason.USER_MARKED_SPAM)
        assertMark(null, result)
    }

    @Test
    fun `a message the person moved keeps its mark`() {
        val result = decided(SCAM, PersonDecisions(markedSpamAt = EARLY))
        check(result, Placement.SPAM, Reason.USER_MARKED_SPAM)
        assertMark(SpamFinding.ACCOUNT_THREAT, result)
    }

    @Test
    fun `sorting again gives or takes away the mark, whatever the earlier result was`() {
        for (place in EarlierPlace.entries) {
            val earlier = EarlierResult(place = place, codeProtected = false, sortedAt = LATE)
            assertMark(SpamFinding.ACCOUNT_THREAT, decided(SCAM, PersonDecisions(), earlier))
            assertMark(null, decided(SCAM, PersonDecisions(trusted = true), earlier))
        }
    }

    @Test
    fun `the mark and the other warnings are given apart`() {
        val marked = decided(SCAM, PersonDecisions())
        assertEquals(
            setOf(Warning.SUSPICIOUS_LINK, Warning.SENDER_MISMATCH, Warning.POSSIBLE_SCAM),
            decided("Dear customer. $SCAM", PersonDecisions()).warnings,
        )
        val trusted = decided(SCAM, PersonDecisions(trusted = true))
        assertEquals(marked.warnings - Warning.POSSIBLE_SCAM, trusted.warnings)
    }

    @Test
    fun `sorting again never moves a shown message into spam by an older rule`() {
        val shown = EarlierResult(place = EarlierPlace.SHOWN, codeProtected = false, sortedAt = LATE)
        assertEquals(Placement.INBOX, decided(decisions = rules(words(EARLY)), earlier = shown).placement)
        val newer = rules(words(LATE.plusSeconds(1)))
        assertEquals(Placement.SPAM, decided(decisions = newer, earlier = shown).placement)
        val marked = PersonDecisions(markedSpamAt = EARLY)
        assertEquals(Placement.SPAM, decided(decisions = marked, earlier = shown).placement)
    }

    @Test
    fun `a rule made at the time of the earlier sort does not hide a shown message`() {
        val shown = EarlierResult(place = EarlierPlace.SHOWN, codeProtected = false, sortedAt = LATE)
        val placed =
            listOf(-1L, 0L, 1L).map {
                decided(decisions = rules(words(LATE.plusSeconds(it))), earlier = shown).placement
            }
        assertEquals(listOf(Placement.INBOX, Placement.INBOX, Placement.SPAM), placed)
    }

    @Test
    fun `sorting again may keep spam in spam, and a protected message stays protected`() {
        val spam = EarlierResult(place = EarlierPlace.SPAM, codeProtected = false, sortedAt = LATE)
        assertEquals(Placement.SPAM, decided(decisions = rules(words(EARLY)), earlier = spam).placement)
        val protectedBefore = EarlierResult(place = EarlierPlace.SPAM, codeProtected = true, sortedAt = LATE)
        val result = decided(SCAM, rules(words(EARLY)), protectedBefore)
        assertEquals(Placement.INBOX, result.placement)
        assertTrue(result.codes.isProtected)
        assertMark(null, result)
    }

    @Test
    fun `after sorting again trust and not spam still give the reason for what they held back`() {
        val shown = EarlierResult(place = EarlierPlace.SHOWN, codeProtected = false, sortedAt = LATE)
        val trustedRule = PersonDecisions(trusted = true, spamRules = listOf(words(EARLY)))
        check(decided(decisions = trustedRule, earlier = shown), Placement.INBOX, Reason.USER_TRUSTED_SENDER)
        val cleared = PersonDecisions(notSpamAt = LATE, spamRules = listOf(words(EARLY)))
        check(decided(decisions = cleared, earlier = shown), Placement.INBOX, Reason.USER_NOT_SPAM)
        check(decided(decisions = rules(words(EARLY)), earlier = shown), Placement.INBOX, Reason.PERSON_NUMBER)
    }

    private val acted = EarlierResult(place = EarlierPlace.JUST_ACTED, codeProtected = false, sortedAt = LATE)

    @Test
    fun `after the person's own act an older rule counts again`() {
        check(decided(decisions = rules(words(EARLY)), earlier = acted), Placement.SPAM, Reason.USER_SPAM_RULE)
    }

    @Test
    fun `after the person's own act an older mark counts again`() {
        val marked = PersonDecisions(markedSpamAt = EARLY)
        check(decided(decisions = marked, earlier = acted), Placement.SPAM, Reason.USER_MARKED_SPAM)
    }

    @Test
    fun `after the person's own act a protected message stays protected`() {
        val before = EarlierResult(place = EarlierPlace.JUST_ACTED, codeProtected = true, sortedAt = LATE)
        val result = decided(decisions = rules(words(EARLY)), earlier = before)
        assertEquals(Placement.INBOX, result.placement)
        assertTrue(result.codes.isProtected)
    }
}
