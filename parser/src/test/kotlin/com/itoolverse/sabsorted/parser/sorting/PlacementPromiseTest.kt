// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Random combinations of the person's decisions and rules, earlier results and time-outs, over messages
// that match the patterns. A failure prints the seed and the number of the case, never a text.

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.EarlierPlace
import com.itoolverse.sabsorted.parser.EarlierResult
import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.PersonDecisions
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SenderSpamRule
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.SpamRule
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.WordSpamRule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

private const val SEED = 20_261_229
private const val CASES = 4_000
private const val PAST_THE_LIMIT = 3_000_000_000L
private const val CLOCK_READS = 25

private val BODIES =
    listOf(
        "Your account will be blocked today. Update here: https://kyc-desk.example/form",
        "Instant loan in 5 minutes, apply now: https://loan.example",
        "You won Rs 50,000 in the lucky draw. Claim: https://prize.example",
        "Install https://files.example/bank.apk",
        "482915 is your OTP. Your account will be blocked: https://kyc-desk.example",
        "Rs 500 debited from a/c XX4821. Play rummy and get a bonus: https://play.example",
        "Come to the garden sale on Sunday.",
        "Hello",
    )

private val SENDERS = listOf(PHONE, PHONE, PHONE, SERVICE, PROMO, GOVERNMENT, "56161", "")

private fun <T> Random.maybe(value: () -> T): T? = if (nextInt(3) == 0) value() else null

private fun Random.time() = ARRIVAL.plusSeconds(nextLong(-2, 3))

private fun Random.rule(): SpamRule =
    if (nextBoolean()) {
        SenderSpamRule(SENDERS.random(this), time())
    } else {
        WordSpamRule(listOf(listOf("garden", "account", "loan", "nothing").random(this)), time())
    }

private fun Random.decisions() =
    PersonDecisions(
        blocked = nextInt(10) == 0,
        trusted = nextInt(4) == 0,
        markedSpamAt = maybe { time() },
        notSpamAt = maybe { time() },
        senderNotSpam = nextInt(5) == 0,
        spamRules = List(if (nextBoolean()) 0 else nextInt(1, 4)) { rule() },
    )

private fun Random.facts(): SenderFacts {
    val known = { Known.entries.random(this) }
    return if (nextBoolean()) STRANGER else SenderFacts(known(), known(), known())
}

private fun Random.earlier() = maybe { EarlierResult(EarlierPlace.entries.random(this), nextInt(5) == 0, time()) }

/** Half of the cases run out of time at some reading of the clock. */
private fun Random.sorter(): MessageSorter {
    if (nextBoolean()) return sorter
    val after = nextInt(1, CLOCK_READS)
    var reads = 0
    return MessageSorter(LIST) { if (reads++ < after) 0L else PAST_THE_LIMIT }
}

private class Tried(
    val sender: String,
    val body: String,
    val facts: SenderFacts,
    val decisions: PersonDecisions,
    val earlier: EarlierResult?,
    val result: SortResult,
)

private fun cases(): List<Tried> {
    val random = Random(SEED)
    return List(CASES) {
        val sender = SENDERS.random(random)
        val body = BODIES.random(random)
        val facts = random.facts()
        val decisions = random.decisions()
        val earlier = random.earlier()
        val result = random.sorter().sort(message(sender, body), facts, decisions, earlier = earlier)
        Tried(sender, body, facts, decisions, earlier, result)
    }
}

/** Spam that the person did not ask for. */
private fun unasked(case: Tried): Boolean {
    if (case.result.placement != Placement.SPAM) return false
    return when (case.result.reason) {
        Reason.USER_MARKED_SPAM -> case.decisions.markedSpamAt == null

        Reason.USER_SPAM_RULE -> case.decisions.spamRules.isEmpty()

        // A failed run gives its own reason only when no decision placed the message.
        else -> true
    }
}

// What the patterns find in each body when nothing keeps the mark away.
private val MATCHES = BODIES.associateWith { sorted(PHONE, it).possibleScam }

/** RULE-40, from what the sorter was told; a run that failed marks nothing. */
private fun expectedMark(tried: Tried) =
    MATCHES.getValue(tried.body).takeIf {
        tried.result.byRules.reason != Reason.SORTING_FAILED &&
            tried.sender == PHONE &&
            listOf(tried.facts.savedContact, tried.facts.nearContact, tried.facts.wroteTo).all { it == Known.NO } &&
            !tried.decisions.trusted &&
            !tried.decisions.senderNotSpam &&
            tried.decisions.notSpamAt == null &&
            !tried.result.codes.isProtected
    }

class PlacementPromiseTest {
    private val cases = cases()

    @Test
    fun `a message goes to spam by the person's own mark or rules only`() {
        assertEquals(emptyList<Int>(), cases.indices.filter { unasked(cases[it]) }.take(10), "seed $SEED")
        assertTrue(cases.count { it.result.reason == Reason.USER_MARKED_SPAM } > 50)
        assertTrue(cases.count { it.result.reason == Reason.USER_SPAM_RULE } > 50)
        assertTrue(cases.count { it.result.reason == Reason.SORTING_FAILED } > 50)
    }

    @Test
    fun `the mark is given exactly where RULE-40 allows it, and says what matched`() {
        val wrong =
            cases.indices.filter {
                val result = cases[it].result
                val expected = expectedMark(cases[it])
                result.possibleScam != expected || (Warning.POSSIBLE_SCAM in result.warnings) != (expected != null)
            }
        assertEquals(emptyList<Int>(), wrong.take(10), "seed $SEED")
        assertTrue(cases.count { it.result.possibleScam != null } > 50)
        assertTrue(cases.count { it.result.possibleScam != null && it.earlier != null } > 20)
    }
}
