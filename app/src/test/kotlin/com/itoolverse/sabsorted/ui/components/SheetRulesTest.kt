package com.itoolverse.sabsorted.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SheetRulesTest {
    @Test
    fun `columns are as many as keep the widest word whole`() {
        assertEquals(3, columnsThatFit(listOf(3, 2, 1), widest = 100, width = 308, gap = 4))
        assertEquals(2, columnsThatFit(listOf(3, 2, 1), widest = 101, width = 308, gap = 4))
        assertEquals(1, columnsThatFit(listOf(3, 2, 1), widest = 900, width = 308, gap = 4))
        assertEquals(1, columnsThatFit(listOf(3, 1), widest = 101, width = 308, gap = 4))
    }

    @Test
    fun `an unknown total gives no fraction`() {
        assertNull(sortingFraction(0, null, SortingState.RUNNING))
        assertNull(sortingFraction(5, 0, SortingState.PAUSED))
    }

    @Test
    fun `a known total gives a fraction that stays inside the bar`() {
        assertEquals(0.25f, sortingFraction(5, 20, SortingState.RUNNING))
        assertEquals(1f, sortingFraction(30, 20, SortingState.RUNNING))
        assertEquals(0f, sortingFraction(-1, 20, SortingState.PAUSED))
        assertEquals(1f, sortingFraction(0, null, SortingState.DONE))
    }
}
