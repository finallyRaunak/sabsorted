// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.derived.SyncKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class DeathWhileMakingTest {
    @get:Rule val app = KeeperFixture(flush = false)

    @Test
    fun aDeathWhileTheFirstFileIsMadeSetsNothingAside() {
        app.atEveryStep(
            prepare = {},
            work = { keeper -> keeper.user { it.dao().info() } },
            check = { name ->
                assertNotNull(name, runBlocking { app.start().user { it.dao().info() } })
                assertEquals(name, emptyList<Any>(), app.setAside())
                assertNull(name, app.phone.state.value.userDataSetAsideAt)
            },
        )
    }

    @Test
    fun aDeathWhileDerivedDataIsRemadeStillLeavesTheLossNoted() {
        app.atEveryStep(
            prepare = {
                app.fill()
                runBlocking { app.start().derived { it.dao().putState(SyncKey.IMPORT_TOTAL, "kept") } }
                app.finishImport()
                app.derivedFile.writeText("made up ".repeat(1_000))
            },
            work = { keeper -> keeper.derived { it.dao().count() } },
            check = { name ->
                val keeper = app.start()
                assertEquals(name, 0, runBlocking { keeper.derived { it.dao().count() } })
                assertEquals(name, NOW, runBlocking { keeper.user { it.dao().info() } }?.derivedLostAt)
                assertEquals(name, emptyList<Any>(), app.setAside())
            },
        )
    }
}
