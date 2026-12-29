// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BankAmountsTest {
    private fun paise(body: String) = MessageText.of(body).words.mapNotNull { it.amount?.paise }

    private fun read(
        expected: Long,
        vararg bodies: String,
    ) = bodies.forEachIndexed { case, body -> assertEquals(listOf(expected), paise(body), "case $case") }

    private fun none(vararg bodies: String) =
        bodies.forEachIndexed { case, body -> assertEquals(emptyList<Long>(), paise(body), "case $case") }

    @Test
    fun `a number with two decimals after a bank label is an amount`() {
        for (label in listOf("dr", "CR", "wdl", "pos", "bal", "lmt", "dues", "limit", "balance")) {
            read(104_500, "$label 1,045.00", "$label: 1045.00", "X $label 1,045.00 Y")
        }
        read(104_500, "Bal. 1,045.00", "LMT.1045.00")
        read(1_989_550_000, "AVL LMT 1,98,95,500.00")
    }

    @Test
    fun `other numbers without a marker stay plain`() {
        none(
            "bal 1045",
            "bal 1045.5",
            "bal 1045.000",
            "bal 10,45,00",
            "total 1045.00",
            "bal is 1045.00",
            "bal. Then. 1045.00",
            "bal - 1045.00",
        )
    }

    @Test
    fun `a small one needs an account or a masked number in its sentence`() {
        read(1_030, "Dr 10.30 AC 0032", "a/c XX4821 bal 10.30", "bal 10.30 on XX4821", "ending 4821 bal 10.30")
        read(10_000, "bal 100.00")
        none("Dr 10.30", "Dr 10.30, bring your card", "AC 0032. bal 10.30", "AC repair bal 10.30")
    }

    @Test
    fun `a long run of small numbers is read in time`() {
        val started = System.nanoTime()
        paise("bal 1.00 ".repeat(5_000))
        assertEquals(true, System.nanoTime() - started < 2_000_000_000L)
    }

    @Test
    fun `a counted thing is not money`() {
        val units =
            listOf("mb", "GB", "kb", "min", "mins", "pts", "points", "units", "km", "kg", "ltr", "%", " %")
        none(*units.map { "Data bal 150.00 $it" }.toTypedArray())
        none("bal 150.00%")
        read(15_000, "bal 150.00. Min balance", "bal 150.00, sms STOP")
    }

    @Test
    fun `ac names an account only before three digits or more`() {
        none("AC 15 bal 10.30", "Dr 10.30 AC 2")
        read(1_030, "AC 003 bal 10.30")
    }

    @Test
    fun `sms and a minimum due after a number are not units`() {
        read(4_500_000, "BAL 45,000.00 SMS BLOCK to 000")
        val after = listOf("due", "amt", "amount", "bal", "balance", "payment")
        for (word in after) assertEquals(listOf(50_000L), paise("DR 500.00 MIN $word"), word)
        none("bal 150.00 min", "Data bal 150.00 MB")
    }
}
