// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.identity

import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** While this phone's numbers are unknown, a stored print is tried with the message's own addresses left out. */
class UnknownNumbersPrintTest {
    private fun message(recipients: Int) =
        storedMms(
            id = 1,
            parties =
                listOf(Party(PartyRole.FROM, phoneSender(100))) +
                    (1..recipients).map { Party(PartyRole.TO, phoneSender(it)) },
        )

    private fun fits(
        recipients: Int,
        vararg own: Int,
    ): Boolean {
        val message = message(recipients)
        val print = exactPrintOf(message, OwnNumbers(own.map { phoneSender(it) }))
        return isPrintOf(print, message, OwnNumbers(isUnknown = true))
    }

    @Test
    fun oneNumberIsFoundAmongAnyNumberOfRecipients() {
        assertTrue(fits(1, 1))
        assertTrue(fits(40, 40))
    }

    @Test
    fun twoNumbersAreFoundAmongFewRecipientsOnly() {
        assertTrue(fits(7, 1, 7))
        assertFalse(fits(20, 1, 20))
    }

    @Test
    fun anotherMessagesPrintDoesNotFit() {
        val other = exactPrintOf(storedMms(id = 1, parties = message(3).parties, dateMs = 1_000), OwnNumbers())

        assertFalse(isPrintOf(other, message(3), OwnNumbers(isUnknown = true)))
    }
}
