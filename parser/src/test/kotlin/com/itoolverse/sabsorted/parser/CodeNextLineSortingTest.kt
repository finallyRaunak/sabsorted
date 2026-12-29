// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.sorting.ARRIVAL
import com.itoolverse.sabsorted.parser.sorting.ZONE
import com.itoolverse.sabsorted.parser.sorting.sorted
import com.itoolverse.sabsorted.parser.sorting.sorter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant

private const val SENDER = "AX-KARTLY-S"
private const val BODY = "Your Kartly code is:\n\n338812"

class CodeNextLineSortingTest {
    private val rules = PersonDecisions(spamRules = listOf(SenderSpamRule(SENDER, Instant.EPOCH)))

    @Test
    fun `the quick check rings on the codes channel despite a sender rule`() {
        val quick = sorter.quickCheck(SENDER, BODY, ARRIVAL, ZONE, coveredBySenderRule = true)
        assertEquals(AlertChannel.CODES, quick.channel)
        assertEquals(listOf("338812"), quick.codes.codes.map { it.value })
    }

    @Test
    fun `full sorting keeps it as a code and in the inbox despite a sender rule`() {
        val plain = sorted(SENDER, BODY)
        assertEquals(Category.OTP, plain.category)
        assertEquals(listOf("338812"), plain.codes.codes.map { it.value })
        assertEquals(Placement.INBOX, sorted(SENDER, BODY, decisions = rules).placement)
    }
}
