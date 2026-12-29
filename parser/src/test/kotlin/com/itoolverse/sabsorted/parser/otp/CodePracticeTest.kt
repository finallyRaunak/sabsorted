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
    private fun result(message: LabelledSms) =
        findCodes(MessageText.of(message.sms.body), Instant.ofEpochMilli(message.sms.receivedAtMillis), INDIA)

    @Test
    fun `every expected code is found and nothing else is offered`() {
        val wrong =
            PracticeSet.all
                .filter { message ->
                    result(message).codes.map { it.value }.sorted() != message.expected.codes.sorted()
                }.map { it.id }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `protection is what the label says`() {
        val wrong =
            PracticeSet.all
                .filter { result(it).isProtected != it.expected.codeProtected }
                .map { it.id }
        assertEquals(emptyList<String>(), wrong)
    }
}
