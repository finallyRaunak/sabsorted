// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class StartAfterDerivedLossTest {
    @get:Rule
    val world = KeeperWorld()

    @Test
    fun `derived db deleted - a start and the import give back what the person decided`() =
        runBlocking<Unit> {
            val phone = DecidedPhone(world)
            phone.fill()
            world.loseDerived()

            phone.start()

            // A file is found missing by a new process, which holds no Undo from before.
            phone.assertAsBeforeTheLoss()
        }
}
