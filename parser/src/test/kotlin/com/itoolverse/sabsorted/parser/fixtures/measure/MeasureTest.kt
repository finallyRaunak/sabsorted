// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.corpus.Expected
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.Language
import com.itoolverse.sabsorted.parser.fixtures.corpus.on
import com.itoolverse.sabsorted.parser.fixtures.corpus.paise
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MeasureTest {
    private fun Measurement.of(vararg names: String) = names.map { known.counts()[it] }

    private fun Measurement.ids(name: String) = known.ids(name)

    private fun Measurement.possible(vararg names: String) = names.map { known.possible("$it.all") }

    @Test
    fun `a category is wrong for the one given and missed for the one expected, by language`() {
        val message = labelled(category = ExpectedCategory.MONEY, language = Language.HINDI)
        val measured = counted(result(message, category = Category.ORDERS))

        assertEquals(
            listOf(1, 1, 1, 1, 0, 0),
            measured.of(
                "category-orders-wrong.all",
                "category-orders-wrong.hindi",
                "category-money-missed.all",
                "category-money-missed.hindi",
                "category-money-missed.english",
                "category-money-wrong.all",
            ),
        )
    }

    @Test
    fun `each code of a message counts by itself and only a whole code is right`() {
        val message = labelled(expected = Expected(codes = listOf("1111", "2222")))
        val measured = counted(result(message, codes = listOf("111", "3333")))

        assertEquals(listOf(2, 2), measured.of("code-missed.all", "wrong-code.all"))
        assertEquals(listOf(message.id, message.id), measured.ids("code-missed.all"))
    }

    @Test
    fun `a message that must not be spam counts when it is put in spam`() {
        val real = labelled(1)
        val advert = labelled(2, expected = Expected(mayBeSpam = true))
        val measured = counted(result(real, placement = Placement.SPAM), result(advert, placement = Placement.SPAM))

        assertEquals(listOf(1), measured.of("real-in-spam.all"))
        assertEquals(listOf(real.id), measured.ids("real-in-spam.all"))
    }

    @Test
    fun `a real message marked as possible scam counts, and marked spam does not`() {
        val mark = setOf(Warning.POSSIBLE_SCAM)
        val real = labelled(1)
        val advert = labelled(2, expected = Expected(mayBeSpam = true))
        val measured = counted(result(real, warnings = mark), result(advert, warnings = mark))

        assertEquals(listOf(1, 0, 0), measured.of("real-marked.all", "spam-not-marked.all", "real-in-spam.all"))
        assertEquals(listOf(real.id), measured.ids("real-marked.all"))
        assertEquals(listOf(1, 1), measured.possible("real-marked", "spam-not-marked"))
    }

    @Test
    fun `spam without the mark is not marked`() {
        val advert = labelled(expected = Expected(mayBeSpam = true))
        val measured = counted(result(advert, warnings = setOf(Warning.SUSPICIOUS_LINK)))

        assertEquals(listOf(1, 0), measured.of("spam-not-marked.all", "real-marked.all"))
    }

    @Test
    fun `the mark is counted by its own counts, never among the other warnings`() {
        val labels = Expected(suspicious = true, warnings = setOf(Warning.SUSPICIOUS_LINK))
        val marked = setOf(Warning.SUSPICIOUS_LINK, Warning.POSSIBLE_SCAM)
        val expected = result(labelled(1, expected = labels), warnings = marked)
        val unexpected = result(labelled(2), warnings = setOf(Warning.POSSIBLE_SCAM))
        val measured = counted(expected, unexpected)

        assertEquals(listOf(0, 0, 0), measured.of("warning-wrong.all", "warning-kind.all", "warning-missed.all"))
    }

    @Test
    fun `a real message put in offers counts, and an offer or spam there does not`() {
        val person = labelled(1, ExpectedCategory.PEOPLE)
        val offer = labelled(2, ExpectedCategory.OFFERS)
        val advert = labelled(3, ExpectedCategory.PEOPLE, Expected(mayBeSpam = true))
        val measured = counted(*listOf(person, offer, advert).map { result(it, Category.OFFERS) }.toTypedArray())

        assertEquals(listOf(person.id), measured.ids("real-in-offers.all"))
    }

    @Test
    fun `a value that differs is wrong and a value not read is missed`() {
        val labels =
            Expected(
                amountPaise = paise("10"),
                payee = "Asha",
                transactionDate = on("2026-11-01"),
                dueDate = on("2026-11-02"),
            )
        val different =
            result(
                labelled(1, expected = labels),
                amountPaise = paise("11"),
                payee = "Ravi",
                transactionDate = on("2026-11-03"),
                dueDate = on("2026-11-04"),
            )
        val nothing = result(labelled(2, expected = labels))
        val measured = counted(different, nothing)

        listOf("amount", "payee", "date", "due").forEach { value ->
            assertEquals(listOf(different.message.id), measured.ids("$value-wrong.all"), value)
            assertEquals(listOf(nothing.message.id), measured.ids("$value-missed.all"), value)
        }
    }

    @Test
    fun `a value shown for a message that states none is wrong`() {
        val shown = result(labelled(), amountPaise = paise("5"), payee = "Ravi", dueDate = on("2026-11-04"))

        assertEquals(
            listOf(1, 1, 1, 0),
            counted(shown).of("amount-wrong.all", "payee-wrong.all", "due-wrong.all", "date-wrong.all"),
        )
    }

    @Test
    fun `a payee may differ in capitals, and a date that was only assumed is not a stated one`() {
        val message = labelled(expected = Expected(payee = "Asha"))
        val read = result(message, payee = "ASHA", transactionDate = on("2026-11-10"), dateStated = false)

        assertEquals(listOf(0, 0), counted(read).of("payee-wrong.all", "date-wrong.all"))
    }

    @Test
    fun `how long a code is valid is counted only where it is labelled`() {
        val labels = Expected(codes = listOf("1111"), validMinutes = 10)
        val codes = listOf("1111")
        val other = result(labelled(1, expected = labels), codes = codes, minutes = 5)
        val assumed = result(labelled(2, expected = labels), codes = codes)
        val right = result(labelled(3, expected = labels), codes = codes, minutes = 10)
        val open = result(labelled(4, expected = Expected(codes = codes)), codes = codes, minutes = 5)
        val measured = counted(other, assumed, right, open)

        assertEquals(listOf(other.message.id), measured.ids("code-time-wrong.all"))
        assertEquals(listOf(assumed.message.id), measured.ids("code-time-missed.all"))
    }

    @Test
    fun `the lifetime of each labelled code is checked`() {
        val labels = Expected(codes = listOf("1111", "2222"), validMinutes = 10, minutesByCode = mapOf("2222" to 5))
        val read = result(labelled(expected = labels), codes = listOf("1111", "2222"), minutes = 10)

        assertEquals(listOf(1, 0), counted(read).of("code-time-wrong.all", "code-time-missed.all"))
        assertEquals(listOf(2, 2), counted(read).possible("code-time-wrong", "code-time-missed"))
    }

    @Test
    fun `a code lifetime one second longer than labelled is wrong`() {
        val labels = Expected(codes = listOf("1111"), validMinutes = 10)
        val read = result(labelled(expected = labels), codes = listOf("1111"), seconds = 601)

        assertEquals(listOf(1, 0), counted(read).of("code-time-wrong.all", "code-time-missed.all"))
    }

    @Test
    fun `a wrong value is out of the messages where one was shown`() {
        val labels = Expected(codes = listOf("1111"), validMinutes = 10, amountPaise = paise("10"), payee = "Asha")
        val shown = result(labelled(1, expected = labels), codes = listOf("1111"), minutes = 10, payee = "Ravi")
        val silent = result(labelled(2, expected = labels))
        val open = result(labelled(3), codes = listOf("2222"), minutes = 5, dueDate = on("2026-11-04"))
        val measured = counted(shown, silent, open)

        assertEquals(
            listOf(0, 1, 0, 1, 1),
            measured.possible("amount-wrong", "payee-wrong", "date-wrong", "due-wrong", "code-time-wrong"),
        )
    }

    @Test
    fun `a warning of another kind, and each expected one not shown, are counted`() {
        val labels = Expected(suspicious = true, warnings = setOf(Warning.SENDER_MISMATCH))
        val read = result(labelled(expected = labels), warnings = setOf(Warning.SUSPICIOUS_LINK))
        val measured = counted(read)

        assertEquals(listOf(0, 1, 1), measured.of("warning-wrong.all", "warning-kind.all", "warning-missed.all"))
        assertEquals(listOf(0, 1, 1), measured.possible("warning-wrong", "warning-kind", "warning-missed"))
    }

    @Test
    fun `a warning where none is expected counts once for the message`() {
        val both = setOf(Warning.SUSPICIOUS_LINK, Warning.SENDER_MISMATCH)
        val measured = counted(result(labelled(), warnings = both))

        assertEquals(listOf(1, 0), measured.of("warning-wrong.all", "warning-missed.all"))
        assertEquals(listOf(1, 0), measured.possible("warning-wrong", "warning-missed"))
    }

    @Test
    fun `where the kind of warning is not labelled only its presence is counted`() {
        val expected = Expected(suspicious = true)
        val some = result(labelled(1, expected = expected), warnings = setOf(Warning.SUSPICIOUS_LINK))
        val none = result(labelled(2, expected = expected))
        val measured = counted(some, none)

        assertEquals(listOf(0, 0, 1), measured.of("warning-wrong.all", "warning-kind.all", "warning-missed.all"))
        assertEquals(listOf(0, 0, 2), measured.possible("warning-wrong", "warning-kind", "warning-missed"))
    }

    @Test
    fun `a brand is wrong on any sender but the business header with its code`() {
        val right = result(labelled(1), brandId = "DMQUIL")
        val otherCode = result(labelled(2), brandId = "DMKITE")
        val phone = result(labelled(3, sender = phoneSender(n = 1)), brandId = "DMQUIL")
        val measured = counted(right, otherCode, phone)

        assertEquals(listOf(otherCode.message.id, phone.message.id), measured.ids("brand-wrong-sender.all"))
        assertEquals(listOf(phone.message.id), measured.ids("brand-on-phone.all"))
    }

    @Test
    fun `falling to general and failing to sort are counted`() {
        val money = result(labelled(1, ExpectedCategory.MONEY), reason = Reason.SORTING_FAILED)
        val general = result(labelled(2))

        assertEquals(listOf(1, 1), counted(money, general).of("fell-to-general.all", "sorting-failed.all"))
    }

    @Test
    fun `a third script is in the totals only`() {
        val message = labelled(category = ExpectedCategory.MONEY, language = Language.OTHER)
        val counts = counted(result(message)).known.counts()

        assertEquals(1, counts["category-money-missed.all"])
        assertEquals(
            0,
            listOf("english", "hindi", "hinglish").sumOf { counts.getValue("category-money-missed.$it") },
        )
    }

    @Test
    fun `made-up banks are run as money senders and other codes have no category`() {
        val bank = labelled(1, ExpectedCategory.MONEY)
        val other = labelled(2, ExpectedCategory.GENERAL, sender = "AX-DMZIPB-S")
        val brands =
            BANKS +
                com.itoolverse.sabsorted.parser.fixtures.corpus.BrandList(
                    businesses =
                        listOf(
                            com.itoolverse.sabsorted.parser.fixtures.corpus
                                .Brand("DMZIPB", emptyList()),
                        ),
                )
        val counts = measure(listOf(bank, other), brands).known.counts()

        assertEquals(0, counts["category-money-missed.all"])
        assertEquals(0, counts["category-general-missed.all"])
        assertEquals(0, counts["brand-wrong-sender.all"])
    }
}
