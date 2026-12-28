// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import org.junit.Assert.assertFalse
import org.junit.Test

class ComposeStateTest {
    @Test
    fun `the screen state prints neither the number nor the text`() {
        val shown = ComposeState(true, NUMBER, "made-up secret", SendState.SENT).toString()

        assertFalse(NUMBER in shown)
        assertFalse("secret" in shown)
    }
}
