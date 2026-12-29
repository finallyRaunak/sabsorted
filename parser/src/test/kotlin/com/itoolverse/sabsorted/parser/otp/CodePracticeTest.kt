// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant

class CodePracticeTest {
    // Its only code word is a weak one, and it has neither a use word nor a direct form (RULE-18).
    private val beyondTheRules = setOf("practice-otp-011")

    private fun result(message: LabelledSms) =
        findCodes(MessageText.of(message.sms.body), Instant.ofEpochMilli(message.sms.receivedAtMillis), INDIA)

    @Test
    fun `every code the rules can find is found and nothing else is offered`() {
        val wrong =
            PracticeSet.all
                .filter { message ->
                    result(message).codes.map { it.value }.sorted() != message.expected.codes.sorted()
                }.map { it.id }
        assertEquals(beyondTheRules, wrong.toSet())
    }

    @Test
    fun `protection is what the label says`() {
        val wrong =
            PracticeSet.all
                .filter { result(it).isProtected != it.expected.codeProtected }
                .map { it.id }
        assertEquals(beyondTheRules, wrong.toSet())
    }
}
