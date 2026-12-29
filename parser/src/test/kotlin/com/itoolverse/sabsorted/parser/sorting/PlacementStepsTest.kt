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
    fun `not spam holds back a pattern, for the message and for the sender`() {
        for (decisions in listOf(PersonDecisions(notSpamAt = EARLY), PersonDecisions(senderNotSpam = true))) {
            check(decided(SCAM, decisions), Placement.INBOX, Reason.USER_NOT_SPAM)
        }
    }

    @Test
    fun `not spam for a sender does not stop the person's rules`() {
        val decisions = PersonDecisions(senderNotSpam = true, spamRules = listOf(words(EARLY)))
        check(decided(decisions = decisions), Placement.SPAM, Reason.USER_SPAM_RULE)
    }

    @Test
    fun `step 4 trust is the reason only when it held something back`() {
        check(decided(SCAM, PersonDecisions(trusted = true)), Placement.INBOX, Reason.USER_TRUSTED_SENDER)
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
    fun `steps 6 and 7 are for an unknown number only`() {
        val scam = decided(SCAM, PersonDecisions())
        check(scam, Placement.SPAM, Reason.SPAM_SCAM_PATTERN)
        assertEquals(SpamFinding.ACCOUNT_THREAT, scam.evidence.finding)
        check(decided(LOAN, PersonDecisions()), Placement.SPAM, Reason.SPAM_BULK_NUMBER)
        assertEquals(Placement.INBOX, sorted(SERVICE, SCAM).placement)
        assertEquals(Placement.INBOX, decided(SCAM, PersonDecisions(), facts = SenderFacts()).placement)
    }

    @Test
    fun `sorting again never moves a shown message into spam`() {
        val shown = EarlierResult(place = EarlierPlace.SHOWN, codeProtected = false, sortedAt = LATE)
        val pattern = decided(SCAM, PersonDecisions(), shown)
        assertEquals(Placement.INBOX, pattern.placement)
        assertEquals(null, pattern.byRules.spam)
        assertEquals(Placement.INBOX, decided(decisions = rules(words(EARLY)), earlier = shown).placement)
        val newer = rules(words(LATE.plusSeconds(1)))
        assertEquals(Placement.SPAM, decided(decisions = newer, earlier = shown).placement)
        val marked = PersonDecisions(markedSpamAt = EARLY)
        assertEquals(Placement.SPAM, decided(decisions = marked, earlier = shown).placement)
    }

    @Test
    fun `sorting again may keep spam in spam, and a protected message stays protected`() {
        val spam = EarlierResult(place = EarlierPlace.SPAM, codeProtected = false, sortedAt = LATE)
        assertEquals(Placement.SPAM, decided(SCAM, PersonDecisions(), spam).placement)
        val protectedBefore = EarlierResult(place = EarlierPlace.SPAM, codeProtected = true, sortedAt = LATE)
        val result = decided(SCAM, rules(words(EARLY)), protectedBefore)
        assertEquals(Placement.INBOX, result.placement)
        assertTrue(result.codes.isProtected)
    }

    @Test
    fun `after sorting again trust and not spam still give the reason for what they held back`() {
        val shown = EarlierResult(place = EarlierPlace.SHOWN, codeProtected = false, sortedAt = LATE)
        val trusted = PersonDecisions(trusted = true)
        check(decided(SCAM, trusted, shown), Placement.INBOX, Reason.USER_TRUSTED_SENDER)
        val trustedRule = PersonDecisions(trusted = true, spamRules = listOf(words(EARLY)))
        check(decided(decisions = trustedRule, earlier = shown), Placement.INBOX, Reason.USER_TRUSTED_SENDER)
        check(decided(SCAM, PersonDecisions(senderNotSpam = true), shown), Placement.INBOX, Reason.USER_NOT_SPAM)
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
    fun `after the person's own act no automatic pattern runs`() {
        for (decisions in listOf(PersonDecisions(), PersonDecisions(trusted = true))) {
            val result = decided(SCAM, decisions, acted)
            check(result, Placement.INBOX, Reason.PERSON_NUMBER)
            assertEquals(null, result.byRules.spam)
        }
    }

    @Test
    fun `after the person's own act a protected message stays protected`() {
        val before = EarlierResult(place = EarlierPlace.JUST_ACTED, codeProtected = true, sortedAt = LATE)
        val result = decided(decisions = rules(words(EARLY)), earlier = before)
        assertEquals(Placement.INBOX, result.placement)
        assertTrue(result.codes.isProtected)
    }

    @Test
    fun `what the rules alone say keeps the pattern that a decision overrides`() {
        val result = decided(SCAM, PersonDecisions(trusted = true))
        assertEquals(Reason.SPAM_SCAM_PATTERN, result.byRules.spam)
        assertEquals(Reason.PERSON_NUMBER, result.byRules.reason)
    }
}
