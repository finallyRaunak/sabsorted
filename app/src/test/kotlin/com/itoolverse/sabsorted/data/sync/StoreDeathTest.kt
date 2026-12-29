// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

private const val CALLS_AT_LEAST = 6

class StoreDeathTest {
    @get:Rule
    val world = SyncWorld()

    private fun breakAtEveryCall(dies: Boolean) =
        runBlocking<Unit> {
            val case = ImportCase(world, count = 1_203)
            case.prepare()
            var call = 1
            while (case.breakAtStoreCall(call, dies)) call++
            check(call > CALLS_AT_LEAST) { "too few store calls: $call" }
        }

    @Test
    fun `a death at each call of the store in a 1,203 message import loses and doubles nothing`() =
        breakAtEveryCall(dies = true)

    @Test
    fun `a failed answer at each call of the store loses and doubles nothing`() = breakAtEveryCall(dies = false)
}
