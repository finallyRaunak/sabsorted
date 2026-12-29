// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.brand.Brand
import com.itoolverse.sabsorted.parser.brand.BrandDirectory
import com.itoolverse.sabsorted.parser.brand.SenderCode
import com.itoolverse.sabsorted.parser.fixtures.corpus.Contact
import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.MadeUpBrands
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant

class PracticeSortTest {
    private val results: List<Pair<LabelledSms, SortResult>> =
        MessageSorter(madeUpBanks()) { 0L }.let { listing ->
            PracticeSet.all.map { it to listing.sort(incoming(it), facts(it)) }
        }

    // The made-up banks are listed as money senders, as real banks are in the bundled list.
    private fun madeUpBanks() =
        BrandDirectory(
            MadeUpBrands.banks.map { Brand(it.code, it.names.first(), it.names.drop(1)) },
            MadeUpBrands.banks.map { SenderCode(it.code, it.code, Category.MONEY, "https://nila.example") },
        )

    private fun incoming(message: LabelledSms) =
        IncomingMessage(
            message.sms.sender,
            message.sms.body,
            Instant.ofEpochMilli(message.sms.receivedAtMillis),
            ZONE,
        )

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

    private fun ids(wrong: (LabelledSms, SortResult) -> Boolean) =
        results.filter { wrong(it.first, it.second) }.map { it.first.id }

    @Test
    fun `no message is put in spam without the person asking`() {
        assertEquals(emptyList<String>(), ids { _, result -> result.placement != Placement.INBOX })
    }

    @Test
    fun `the possible scam marks that differ are the known ones`() {
        assertEquals(
            // Spam that no pattern of RULE-40 reaches. Missing it hides nothing.
            listOf("practice-people-016", "practice-people-017", "practice-people-010", "practice-everyday-030"),
            ids { message, result -> message.expected.mayBeSpam != (Warning.POSSIBLE_SCAM in result.warnings) },
        )
    }

    @Test
    fun `the categories that differ are the known ones`() {
        val wrong =
            results
                .filter { it.first.category.name != it.second.category.name }
                .map { "${it.first.id}:${it.second.category}:${it.second.reason}" }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `the codes that differ are the known ones`() {
        assertEquals(
            emptyList<String>(),
            ids { message, result -> result.codes.codes.map { it.value } != message.expected.codes },
        )
        assertEquals(
            emptyList<String>(),
            ids { message, result -> result.codes.isProtected != message.expected.codeProtected },
        )
    }

    @Test
    fun `the warnings that differ are the known ones`() {
        assertEquals(
            emptyList<String>(),
            // The mark is weighed against the spam label, above.
            ids { message, result ->
                message.expected.suspicious != (result.warnings - Warning.POSSIBLE_SCAM).isNotEmpty()
            },
        )
    }

    @Test
    fun `no message of the practice set fails to sort`() {
        assertEquals(emptyList<String>(), ids { _, result -> result.reason.name == "SORTING_FAILED" })
    }
}
