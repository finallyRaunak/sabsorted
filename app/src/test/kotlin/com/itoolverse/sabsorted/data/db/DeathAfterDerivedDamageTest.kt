// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.derived.SyncKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val PAGE = 4096

class DeathAfterDerivedDamageTest {
    @get:Rule val app = KeeperFixture(flush = false)

    private var damaged = false

    @Test
    fun aDeathAfterDamageMetByAQueryStillLeavesTheLossNoted() {
        var afterDamage = 0
        app.atEveryStep(
            prepare = {
                app.fill()
                runBlocking {
                    app.start().derived { it.dao().putState(SyncKey.IMPORT_POSITION, "made up ".repeat(4_000)) }
                }
                app.finishImport()
            },
            work = { keeper ->
                damaged = false
                if (keeper.derived { it.dao().count() } != null) {
                    app.derivedFile.overwrite(PAGE, app.derivedFile.length().toInt() - PAGE)
                    damaged = true
                    keeper.derived { database -> SyncKey.entries.map { database.dao().state(it) } }
                    keeper.derived { it.dao().count() }
                }
            },
            check = { name ->
                val keeper = app.start()
                val position =
                    runBlocking {
                        // The first call may be the one that meets the damage.
                        keeper.derived { it.dao().state(SyncKey.IMPORT_POSITION) }
                        keeper.derived { it.dao().state(SyncKey.IMPORT_POSITION) }
                    }
                if (damaged) {
                    afterDamage++
                    assertNull(name, position)
                    assertEquals(name, NOW, runBlocking { keeper.user { it.dao().info() } }?.derivedLostAt)
                }
                assertEquals(name, emptyList<Any>(), app.setAside())
            },
        )
        assertTrue("only $afterDamage deaths after the damage", afterDamage > 10)
    }
}
