// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.Moves
import com.itoolverse.sabsorted.parser.PersonDecisions
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.WordSpamRule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What the sentence of one reason needs from the result, besides what the app already knows. */
private enum class Needs { NOTHING, WORDS, WORDS_AND_BILL, FINDING }

private class Sample(
    val needs: Needs,
    val result: () -> SortResult,
)

private const val SCAM = "Your account will be blocked today. Update here: https://kyc-desk.example/form"

private fun moved(moves: Moves) = sorted(SERVICE, "Hello.", decisions = PersonDecisions(moves = moves))

private val SAMPLES: Map<Reason, Sample> =
    mapOf(
        Reason.USER_BLOCKED_SENDER to
            Sample(Needs.NOTHING) { sorted(PHONE, "Hi", decisions = PersonDecisions(blocked = true)) },
        Reason.USER_MARKED_SPAM to
            Sample(Needs.NOTHING) { sorted(PHONE, "Hi", decisions = PersonDecisions(markedSpamAt = ARRIVAL)) },
        Reason.USER_NOT_SPAM to
            Sample(Needs.NOTHING) { sorted(PHONE, SCAM, decisions = PersonDecisions(senderNotSpam = true)) },
        Reason.USER_TRUSTED_SENDER to
            Sample(Needs.NOTHING) { sorted(PHONE, SCAM, decisions = PersonDecisions(trusted = true)) },
        Reason.USER_SPAM_RULE to
            Sample(Needs.WORDS) {
                val rule = WordSpamRule(listOf("garden"), ARRIVAL)
                sorted(PHONE, "Garden sale.", decisions = PersonDecisions(spamRules = listOf(rule)))
            },
        Reason.SPAM_SCAM_PATTERN to Sample(Needs.FINDING) { sorted(PHONE, SCAM) },
        Reason.SPAM_BULK_NUMBER to
            Sample(Needs.FINDING) { sorted(PHONE, "Instant loan, apply now: https://loan.example") },
        Reason.USER_MOVED_MESSAGE to Sample(Needs.NOTHING) { moved(Moves(message = Category.MONEY)) },
        Reason.USER_MOVED_SENDER to Sample(Needs.NOTHING) { moved(Moves(sender = Category.MONEY)) },
        Reason.SORTING_FAILED to
            Sample(Needs.NOTHING) {
                MessageSorter(LIST) { error("The clock broke.") }.sort(message(PHONE, "Hi"))
            },
        Reason.SAVED_CONTACT to Sample(Needs.NOTHING) { sorted(PHONE, "Hi", CONTACT) },
        Reason.OTP_FOUND to Sample(Needs.WORDS) { sorted(SERVICE, "Use 482915 to verify your account.") },
        Reason.REFUND_UPDATE to Sample(Needs.WORDS) { sorted(SERVICE, "Refund of Rs 899 has been initiated.") },
        Reason.MONEY_MOVED to Sample(Needs.WORDS) { sorted(SERVICE, "Rs 500 debited from a/c XX4821.") },
        Reason.BILL_DUE to
            Sample(Needs.WORDS_AND_BILL) { sorted(SERVICE, "Power bill of Rs 90 is due on 2 Jan.") },
        Reason.TRAVEL_UPDATE to Sample(Needs.WORDS) { sorted(SERVICE, "PNR 4827193650: train delayed.") },
        Reason.DELIVERY_UPDATE to Sample(Needs.WORDS) { sorted(SERVICE, "Your parcel is out for delivery.") },
        Reason.ORDER_UPDATE to Sample(Needs.WORDS) { sorted(SERVICE, "Your appointment is confirmed.") },
        Reason.ENDING_GOVERNMENT to Sample(Needs.NOTHING) { sorted(GOVERNMENT, "Health camp on Sunday.") },
        Reason.ENDING_PROMOTIONAL to Sample(Needs.NOTHING) { sorted(PROMO, "Visit our store.") },
        Reason.OFFER_WORDS to Sample(Needs.WORDS) { sorted(SERVICE, "Two teas for the price of one.") },
        Reason.SENDER_IN_LIST to Sample(Needs.NOTHING) { sorted(LISTED, "Your statement is ready.") },
        Reason.PERSON_NUMBER to Sample(Needs.NOTHING) { sorted(PHONE, "Hi") },
        Reason.NOTHING_MATCHED to Sample(Needs.NOTHING) { sorted(SERVICE, "Hi") },
    )

class EvidenceTest {
    @Test
    fun `every reason has what its sentence quotes`() {
        assertEquals(Reason.entries.toSet(), SAMPLES.keys)
        val wrong =
            SAMPLES.filterNot { (reason, sample) ->
                val result = sample.result()
                val evidence = result.evidence
                val filled =
                    when (sample.needs) {
                        Needs.NOTHING -> true
                        Needs.WORDS -> !evidence.words.isNullOrBlank()
                        Needs.WORDS_AND_BILL -> !evidence.words.isNullOrBlank() && evidence.bill != null
                        Needs.FINDING -> evidence.finding != null
                    }
                result.reason == reason && filled
            }
        assertEquals(emptySet<Reason>(), wrong.keys)
    }

    @Test
    fun `a warning about sharing quotes the code word, never share`() {
        val expected =
            listOf(
                "Do not share OTP 482915 with anyone" to "OTP",
                "Never share your OTP 482915" to "OTP",
                "Do not share this code with anyone: 482915" to "code",
                "Do not share this password: 482915" to "password",
            )
        val found = expected.map { sorted(SERVICE, it.first).evidence.words }
        assertEquals(expected.map { it.second }, found)
    }

    @Test
    fun `a code without a code word is quoted with the word that says what to do`() {
        val expected =
            listOf(
                "Use 482915 to verify your account" to "verify",
                "Use 482915 to sign in to Kartly" to "sign in",
                "verify karne ke liye 4821 daalein" to "verify",
                "सत्यापन के लिए 4821 दर्ज करें" to "सत्यापन",
                "Use 482915 to verify your account. Never share your OTP." to "verify",
            )
        val found = expected.map { sorted(SERVICE, it.first).evidence.words }
        assertEquals(expected.map { it.second }, found)
    }
}
