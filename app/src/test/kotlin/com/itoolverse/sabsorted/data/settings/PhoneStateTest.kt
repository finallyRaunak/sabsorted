// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneStateTest {
    @Test
    fun `a new phone has nothing confirmed, agreed or remembered`() {
        val state = PhoneState()

        assertEquals(emptyMap<Int, String>(), state.simCountries)
        assertEquals(emptyMap<Int, String>(), state.ownNumbers)
        assertEquals(emptySet<Set<String>>(), state.earlierOwnNumbers)
        assertEquals(false, state.ownNumbersUnfinished)
        assertEquals(emptyList<String>(), state.recentSearches)
        assertNull(state.confirmedBinLimit)
        assertFalse(state.purgeSuspended)
        assertFalse(state.settingsWereReset)
        assertFalse(state.phoneStateWasReset)
        assertNull(state.userDataSetAsideAt)
        assertNull(state.lastSeenMs)
        assertFalse(state.appLock)
        assertEquals(UsageConsent.NOT_ASKED, state.usageConsent)
    }

    @Test
    fun `a copy changes only what is named`() {
        val state = PhoneState(recentSearches = listOf("lamp"), lastSeenMs = 5)

        val later = state.copy(lastSeenMs = 9)

        assertEquals(listOf("lamp"), later.recentSearches)
        assertEquals(9L, later.lastSeenMs)
        assertNull(later.copy(lastSeenMs = null).lastSeenMs)
    }

    @Test
    fun `nothing personal is printed`() {
        val state = PhoneState(ownNumbers = mapOf(1 to "+910000000001"), recentSearches = listOf("lamp"))

        assertEquals("PhoneState(content hidden)", state.toString())
    }
}
