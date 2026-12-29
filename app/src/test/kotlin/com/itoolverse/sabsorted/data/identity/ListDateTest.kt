// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.identity

import org.junit.Assert.assertEquals
import org.junit.Test

class ListDateTest {
    private val received = 1_767_225_600_000L
    private val day = 24 * 60 * 60 * 1_000L

    @Test
    fun theStoreDateCountsUnlessTheSendingDateIsMoreThanADayLater() {
        assertEquals(received, listDateOf(received, null))
        assertEquals(received, listDateOf(received, 0))
        assertEquals(received, listDateOf(received, received - 3 * day))
        assertEquals(received, listDateOf(received, received + day))
        assertEquals(received + day + 1, listDateOf(received, received + day + 1))
    }
}
