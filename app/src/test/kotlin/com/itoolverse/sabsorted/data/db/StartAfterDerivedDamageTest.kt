// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class StartAfterDerivedDamageTest {
    @get:Rule
    val world = KeeperWorld()

    @Test
    fun `derived db damaged - a start and the import give back what the person decided`() =
        runBlocking<Unit> {
            val phone = DecidedPhone(world)
            phone.fill()
            world.replace(DERIVED)

            phone.start()

            phone.assertAsBeforeTheLoss()
            phone.assertUndoStillWorks()
        }
}
