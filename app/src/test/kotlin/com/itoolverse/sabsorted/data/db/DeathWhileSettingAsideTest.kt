// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DeathWhileSettingAsideTest {
    @get:Rule val app = KeeperFixture(flush = false)

    @Test
    fun aDeathWhileSettingAsideLosesNothingAndThePersonIsStillTold() {
        val steps =
            app.atEveryStepOfSettingAside {
                app.userFile.writeText("made up ".repeat(1_000))
                mapOf("user.db" to app.userFile.readBytes())
            }
        assertTrue("more steps than $steps expected", steps > 10)
    }
}
