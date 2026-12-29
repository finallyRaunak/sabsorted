// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.brand.Brand
import com.itoolverse.sabsorted.parser.brand.BrandDirectory
import com.itoolverse.sabsorted.parser.fixtures.corpus.Contact
import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.MadeUpBrands
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.money.findMovement
import com.itoolverse.sabsorted.parser.sender.readSender
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.callBackNumbersIn
import com.itoolverse.sabsorted.parser.text.linksIn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PracticeSpamTest {
    private class Read(
        val automaticSpam: Boolean,
        val warned: Boolean,
        val pattern: Boolean,
    )

    // The practice set writes to invented brands, so they stand in for the bundled list.
    private val brands =
        MadeUpBrands.list.run {
            val all = banks + businesses + government
            BrandDirectory(
                all
                    .filter {
                        it.names.isNotEmpty()
                    }.map { Brand(it.code, it.names.first(), it.names.drop(1)) },
                emptyList(),
            )
        }

    private fun facts(message: LabelledSms): SenderFacts {
        val saved =
            when (message.contact) {
                Contact.SAVED -> Known.YES
                Contact.NOT_SAVED -> Known.NO
                Contact.UNKNOWN -> Known.UNKNOWN
            }
        val wroteTo = if (message.wroteTo) Known.YES else Known.NO
        return SenderFacts(savedContact = saved, nearContact = saved, wroteTo = wroteTo)
    }

    private fun read(message: LabelledSms): Read {
        val text = MessageText.of(message.sms.body)
        val links = linksIn(text)
        val kind = readSender(message.sms.sender).kind
        val facts = facts(message)
        val pattern = findPattern(text, links, callBackNumbersIn(text).isNotEmpty())
        val allowed = mayBeAutomaticSpam(kind, facts, false, false, message.expected.codeProtected)
        val namesBrand = brands.namedIn(text)
        val input = WarningInput(kind, facts, findMovement(text, kind), pattern, namesBrand)
        val warned = findWarnings(text, links, input).isNotEmpty()
        return Read(allowed && pattern != null, warned, pattern != null)
    }

    @Test
    fun `no message that must stay out of spam is automatic spam`() {
        val wrong = PracticeSet.all.filter { !it.expected.mayBeSpam && read(it).automaticSpam }.map { it.id }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `warnings are given where the practice set expects them`() {
        val wrong = PracticeSet.all.filter { it.expected.suspicious != read(it).warned }.map { it.id }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `the scams of the practice set are still caught`() {
        val caught = PracticeSet.all.filter { it.expected.mayBeSpam && read(it).pattern }.map { it.id }
        val everyday = listOf("010", "019", "020").map { "practice-everyday-$it" }
        val others = listOf("005", "015", "018").map { "practice-people-$it" }
        assertEquals(everyday + others, caught.sorted())
    }
}
