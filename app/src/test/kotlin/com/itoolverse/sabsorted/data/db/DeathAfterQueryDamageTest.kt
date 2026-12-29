// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The process ends at step n of what follows damage met by a query in a database that was open and healthy.

package com.itoolverse.sabsorted.data.db

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val PAGE = 4096
private const val NOTES = 60

class DeathAfterQueryDamageTest {
    @get:Rule val app = KeeperFixture(flush = false)

    private var damaged: ByteArray? = null

    @Test
    fun aDeathAfterDamageMetByAQueryLosesNothing() {
        var afterDamage = 0
        app.atEveryStep(
            prepare = { app.fill(NOTES) },
            work = { keeper ->
                damaged = null
                if (keeper.user { it.dao().info() } != null) {
                    app.userFile.overwrite(PAGE, app.userFile.length().toInt() - PAGE)
                    damaged = app.userFile.readBytes()
                    keeper.user { it.dao().notesChangedAt(1, 0, NOTES) }
                }
            },
            check = { name ->
                val info = runBlocking { app.start().user { it.dao().info() } }

                assertNotNull(name, info)
                assertFalse(name, app.folder.resolve("user.db.setaside").exists())
                val bytes = damaged
                if (bytes == null) {
                    assertEquals(name, emptyList<Any>(), app.setAside())
                } else {
                    afterDamage++
                    val kept = app.setAside().map { it.resolve("user.db") }.filter { it.isFile }
                    assertArrayEquals(name, bytes, kept.single().readBytes())
                    assertNotEquals(name, "made-up-1", info?.generationId)
                    assertEquals(name, NOW, app.phone.state.value.userDataSetAsideAt)
                }
            },
        )
        assertTrue("only $afterDamage deaths after the damage", afterDamage > 10)
    }
}
