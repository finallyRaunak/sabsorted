// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import com.itoolverse.sabsorted.parser.sender.readSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AutomaticSpamTest {
    private val senders =
        listOf(phoneSender(n = 1), "56161", "", "NILABK", businessSender("NILABK", null)) +
            SenderType.entries.map { businessSender("NILABK", it) }

    private class Case(
        val sender: String,
        val facts: SenderFacts,
        val trusted: Boolean,
        val notSpam: Boolean,
        val code: Boolean,
    ) {
        override fun toString() =
            "$sender ${facts.savedContact} ${facts.nearContact} ${facts.wroteTo} $trusted $notSpam $code"
    }

    private val facts =
        Known.entries.flatMap { saved ->
            Known.entries.flatMap { near ->
                Known.entries.map { wrote -> SenderFacts(saved, null, near, wrote) }
            }
        }

    // Trusted, "Not spam" and code, in every combination.
    private val decisions = (0..7).map { bits -> List(3) { bits and (1 shl it) != 0 } }

    private val cases =
        senders.flatMap { sender ->
            facts.flatMap { known -> decisions.map { (a, b, c) -> Case(sender, known, a, b, c) } }
        }

    // 1 a phone number, 2 and 3 known to be no, 4 no decision, 5 no code.
    private fun expected(case: Case) =
        case.sender == phoneSender(n = 1) &&
            listOf(case.facts.savedContact, case.facts.nearContact, case.facts.wroteTo).all { it == Known.NO } &&
            !case.trusted && !case.notSpam && !case.code

    private fun allowed(case: Case): Boolean {
        val kind = readSender(case.sender).kind
        return mayBeAutomaticSpam(kind, case.facts, case.trusted, case.notSpam, case.code)
    }

    @Test
    fun `automatic spam needs every condition of RULE-40`() {
        assertEquals(senders.size * 27 * 8, cases.size)
        assertEquals(emptyList<String>(), cases.filter { allowed(it) != expected(it) }.map { it.toString() })
        assertEquals(1, cases.count(::allowed))
    }

    @Test
    fun `nothing known about the contact or earlier messages means not spam`() {
        assertEquals(false, mayBeAutomaticSpam(SenderKind.PHONE_NUMBER, SenderFacts(), false, false, false))
    }
}
