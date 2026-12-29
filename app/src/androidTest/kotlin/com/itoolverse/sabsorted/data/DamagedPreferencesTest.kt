// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.PhoneStateStore
import com.itoolverse.sabsorted.data.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The copy of a damaged file is flushed folder and all, which only a device can show to work. Works in a
 * folder of its own. Method names have no spaces: Android 8 cannot load such names.
 */
@RunWith(AndroidJUnit4::class)
class DamagedPreferencesTest {
    private val folder =
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "damaged-preferences-test")
    private val damaged = File(folder, "damaged")
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Before
    fun emptyFolder() {
        folder.deleteRecursively()
        assertTrue(folder.mkdirs())
    }

    @After
    fun tidy() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        folder.deleteRecursively()
    }

    @Test
    fun damagedSettingsAreCopiedAndTheDefaultsRead() {
        val garbage = byteArrayOf(-1, -1, -1, -1, 7, 7, 7)
        val file = File(folder, "settings.preferences_pb")
        file.writeBytes(garbage)
        val phoneState = PhoneStateStore(File(folder, "phone_state.preferences_pb"), damaged, scope)
        val settings = SettingsStore(file, damaged, phoneState, scope)

        runBlocking {
            assertEquals(AppSettings(), settings.settings.first())
            assertTrue(phoneState.state.first().settingsWereReset)
        }

        val copy = damaged.walk().filter { it.isFile }.single()
        assertArrayEquals(garbage, copy.readBytes())
    }
}
