// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import com.itoolverse.sabsorted.lab.KillPoint
import com.itoolverse.sabsorted.lab.LabFlags
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SendCommandsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var kills = 0
    private val bench by lazy { SendBench(folder.newFolder()) }
    private val flags by lazy { LabFlags(folder.newFolder(), bench.log) { kills++ } }

    private fun send(number: String) = sendOnce(bench.sender, flags, number, "made-up", kill = true)

    @Test
    fun `a send that does not start leaves no kill armed`() {
        send("+910000000000")
        bench.platform.roleHeld = false
        send(NUMBER)

        flags.reached(KillPoint.AFTER_HANDOVER)

        assertEquals(0, kills)
    }
}
