// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.corpus.Contact
import com.itoolverse.sabsorted.parser.fixtures.corpus.Expected
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.Language
import com.itoolverse.sabsorted.parser.fixtures.corpus.family
import com.itoolverse.sabsorted.parser.fixtures.corpus.numbered
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RunsTest {
    private fun Measurement.count(name: String) = known.counts().getValue("$name.all")

    private fun Measurement.possible(name: String) = known.possible("$name.all")

    @Test
    fun `the quick check is counted beside full sorting`() {
        val message = labelled(expected = Expected(codes = listOf("7391")))
        val measured = counted(result(message, codes = listOf("7391"), quickCodes = listOf("5550")))

        assertEquals(0, measured.count("code-missed"))
        assertEquals(1, measured.count("quick-code-missed"))
        assertEquals(1, measured.count("quick-wrong-code"))
        assertEquals(1, measured.possible("quick-wrong-code"))
    }

    @Test
    fun `code protection missed and given without cause are counted`() {
        val protectedLabel = result(labelled(1, expected = Expected(codeProtected = true)))
        val open = result(labelled(2), isProtected = true)
        val measured = counted(protectedLabel, open)

        assertEquals(1, measured.count("protection-missed"))
        assertEquals(1, measured.possible("protection-missed"))
        assertEquals(1, measured.count("protection-extra"))
        assertEquals(1, measured.possible("protection-extra"))
    }

    @Test
    fun `codes and general messages in offers have a row of their own`() {
        val messages =
            listOf(
                ExpectedCategory.PEOPLE,
                ExpectedCategory.MONEY,
                ExpectedCategory.ORDERS,
                ExpectedCategory.OTP,
                ExpectedCategory.GENERAL,
                ExpectedCategory.OFFERS,
            ).mapIndexed { at, category -> result(labelled(at + 1, category), Category.OFFERS) }
        val measured = counted(*messages.toTypedArray())

        assertEquals(3, measured.count("real-in-offers"))
        assertEquals(3, measured.possible("real-in-offers"))
        assertEquals(2, measured.count("other-in-offers"))
        assertEquals(2, measured.possible("other-in-offers"))
    }

    @Test
    fun `each count knows how many could have gone wrong`() {
        val full = Expected(codes = listOf("1111", "2222"), amountPaise = 100, payee = "Asha", validMinutes = 5)
        val phone = labelled(2, sender = phoneSender(n = 1), expected = Expected(mayBeSpam = true))
        val shown = result(labelled(1, expected = full), codes = listOf("1111"), minutes = 5, amountPaise = 100)
        val measured = counted(shown, result(phone, payee = "Ravi"))

        val expected =
            mapOf(
                "real-in-spam" to 1,
                "real-marked" to 1,
                "spam-not-marked" to 1,
                "code-missed" to 2,
                "wrong-code" to 1,
                "amount-wrong" to 1,
                "amount-missed" to 1,
                "payee-wrong" to 1,
                "payee-missed" to 1,
                "date-wrong" to 0,
                "date-missed" to 0,
                "code-time-wrong" to 1,
                "code-time-missed" to 1,
                "brand-wrong-sender" to 2,
                "brand-on-phone" to 1,
                "fell-to-general" to 0,
                "sorting-failed" to 2,
            )
        assertEquals(expected, expected.mapValues { measured.possible(it.key) })
    }

    @Test
    fun `a category is missed out of those expected and wrong out of those put there`() {
        val money = result(labelled(1, ExpectedCategory.MONEY), Category.ORDERS)
        val order = result(labelled(2, ExpectedCategory.ORDERS), Category.ORDERS)
        val measured = counted(money, order)

        assertEquals(1, measured.possible("category-money-missed"))
        assertEquals(0, measured.possible("category-money-wrong"))
        assertEquals(1, measured.possible("category-orders-missed"))
        assertEquals(2, measured.possible("category-orders-wrong"))
    }

    @Test
    fun `both runs are counted, each under its own name`() {
        val message = labelled(category = ExpectedCategory.MONEY, language = Language.HINDI)
        val measured = counted(result(message, Category.MONEY), unknown = listOf(result(message)))

        assertEquals(0, measured.counts()["known.fell-to-general.all"])
        assertEquals(1, measured.counts()["unknown.fell-to-general.all"])
        assertEquals(1, measured.counts()["unknown.fell-to-general.hindi"])
    }

    @Test
    fun `in the run with nothing known no contact, reply or made-up bank is told to the sorter`() {
        val drafts =
            family("hand", Language.ENGLISH, phoneSender(n = 1)) {
                val scam = "Your account will be blocked today. Call ${phoneSender(n = 2)}."
                message(1, ExpectedCategory.PEOPLE, scam, Expected(mayBeSpam = true))
                val code = "Your OTP for the gate is 605142."
                message(2, ExpectedCategory.PEOPLE, code, Expected(codes = listOf("605142")), contact = Contact.SAVED)
                val bank = businessSender("DMQUIL", SenderType.SERVICE)
                message(3, ExpectedCategory.MONEY, "Made-up note.", from = bank)
            }
        val measured = measure(numbered("practice", drafts), BANKS)

        assertEquals(emptyList<String>(), measured.known.ids("spam-not-marked.all"))
        assertEquals(listOf("practice-people-001"), measured.unknown.ids("spam-not-marked.all"))
        assertEquals(emptyList<String>(), measured.known.ids("category-money-missed.all"))
        assertEquals(listOf("practice-money-003"), measured.unknown.ids("category-money-missed.all"))
        assertEquals(listOf("practice-people-002"), measured.unknown.ids("category-people-missed.all"))
    }

    @Test
    fun `a code of the bundled list may show its brand in the run with nothing known`() {
        val drafts =
            bundledCodes().keys.mapIndexed { at, code ->
                labelled(at + 1, sender = businessSender(code, SenderType.SERVICE))
            }
        val measured = measure(drafts, BANKS)

        assertEquals(emptyList<String>(), measured.unknown.ids("brand-wrong-sender.all"))
        assertEquals(true, drafts.isNotEmpty())
    }

    @Test
    fun `spam placement is counted in the run it happens in`() {
        val message = labelled()
        val measured = counted(result(message), unknown = listOf(result(message, placement = Placement.SPAM)))

        assertEquals(1, measured.counts()["unknown.real-in-spam.all"])
        assertEquals(0, measured.counts()["known.real-in-spam.all"])
    }
}
