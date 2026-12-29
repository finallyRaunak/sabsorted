// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.money.findMovement
import com.itoolverse.sabsorted.parser.sender.readSender
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PracticeCategoryTest {
    private fun inOrders(message: LabelledSms): Boolean {
        val text = MessageText.of(message.sms.body)
        val sender = readSender(message.sms.sender).kind
        return findRefund(text, findMovement(text, sender)) != null ||
            findTravel(text) != null ||
            findDelivery(text) != null ||
            findOrder(text, sender) != null
    }

    private fun ids(
        category: ExpectedCategory,
        wrong: (LabelledSms) -> Boolean,
    ) = PracticeSet.all.filter { it.category == category && wrong(it) }.map { it.id }

    @Test
    fun `every order of the practice set is claimed`() {
        assertEquals(emptyList<String>(), ids(ExpectedCategory.ORDERS) { !inOrders(it) })
    }

    @Test
    fun `no message from a person is claimed as an order`() {
        assertEquals(emptyList<String>(), ids(ExpectedCategory.PEOPLE, ::inOrders))
    }

    @Test
    fun `every offer has offer wording or a promotional ending, apart from known wordings`() {
        val missed =
            ids(ExpectedCategory.OFFERS) {
                findOffer(MessageText.of(it.sms.body)) == null &&
                    readSender(it.sms.sender).type != MessageType.PROMOTIONAL
            }
        // Free for a period, with no word for getting it (RULE-33).
        assertEquals(listOf("practice-offers-004"), missed)
    }
}
