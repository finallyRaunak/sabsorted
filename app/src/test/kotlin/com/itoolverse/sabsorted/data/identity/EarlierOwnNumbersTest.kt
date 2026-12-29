// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.identity

import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val OLD = "+915550000008"
private const val NEW = "+915550000009"

class EarlierOwnNumbersTest {
    private val message =
        storedMms(
            parties =
                listOf(
                    Party(PartyRole.FROM, "+915550000001"),
                    Party(PartyRole.TO, OLD),
                    Party(PartyRole.TO, NEW),
                ),
        )

    private fun printBy(vararg own: String) = printsOf(message, OwnNumbers(own.toList())).exact

    private val now = OwnNumbers(listOf(NEW), earlier = listOf(listOf(OLD), listOf(OLD, NEW)))

    @Test
    fun `a print made by the present set or by any earlier one is of the message`() {
        for (print in listOf(printBy(NEW), printBy(OLD), printBy(OLD, NEW), printBy())) {
            assertTrue(isPrintOf(print, message, now))
        }
    }

    @Test
    fun `a print made by a set that never was is not`() {
        assertFalse(isPrintOf(printBy(OLD), message, OwnNumbers(listOf(NEW))))
    }

    @Test
    fun `an earlier number does not count as own`() {
        assertFalse(now.isOwn(OLD))
    }
}
