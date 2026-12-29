// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val GARBAGE = byteArrayOf(-1, -1, -1, -1, 7, 7, 7)
private const val ROUNDS = 100

class DamagedFileTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val stores by lazy { TestStores(temporary.root) }

    @After
    fun close() = stores.close()

    private fun settings() = runBlocking { stores.settings.settings.first() }

    private fun state() = runBlocking { stores.phoneState.state.first() }

    private fun copies() =
        stores.damaged
            .walk()
            .filter { it.isFile }
            .toList()

    private fun confirmNever() =
        runBlocking { stores.phoneState.update { it.copy(confirmedBinLimit = BinLimit.NEVER, lastSeenMs = 5) } }

    @Test
    fun `a damaged settings file is kept, the defaults are read and automatic removal stops`() {
        confirmNever()
        stores.settingsFile.writeBytes(GARBAGE)

        assertEquals(AppSettings(), settings())

        assertArrayEquals(GARBAGE, copies().single().readBytes())
        assertTrue(state().settingsWereReset)
        assertTrue(state().purgeSuspended)
        assertNull(state().confirmedBinLimit)
        assertEquals(5L, state().lastSeenMs)
    }

    @Test
    fun `a damaged settings file found while writing takes the change`() {
        stores.settingsFile.writeBytes(GARBAGE)

        assertTrue(runBlocking { stores.settings.update { it.copy(theme = Theme.DARK) } })

        assertEquals(Theme.DARK, settings().theme)
        assertArrayEquals(GARBAGE, copies().single().readBytes())
        assertTrue(state().settingsWereReset)
    }

    @Test
    fun `a second damage does not overwrite the first copy`() {
        stores.settingsFile.writeBytes(GARBAGE)
        settings()
        stores.restart()
        stores.settingsFile.writeBytes(GARBAGE + GARBAGE)
        settings()

        assertEquals(listOf(7, 14), copies().map { it.length().toInt() }.sorted())
    }

    @Test
    fun `when no copy can be made the damaged file is left as it is`() {
        stores.damaged.writeText("in the way")
        stores.settingsFile.writeBytes(GARBAGE)

        val failure = assertThrows(SettingsUnavailable::class.java) { settings() }
        assertNull(failure.cause)
        assertFalse(runBlocking { stores.settings.update { it.copy(theme = Theme.DARK) } })

        assertArrayEquals(GARBAGE, stores.settingsFile.readBytes())
        assertFalse(state().settingsWereReset)
    }

    @Test
    fun `the copy is tried again once there is room for it`() {
        stores.damaged.writeText("in the way")
        stores.settingsFile.writeBytes(GARBAGE)
        assertThrows(SettingsUnavailable::class.java) { settings() }

        stores.damaged.delete()

        assertEquals(AppSettings(), settings())
        assertArrayEquals(GARBAGE, copies().single().readBytes())
    }

    @Test
    fun `when the reset cannot be noted the damaged file is left as it is`() {
        stores.phoneStateFile.mkdirs()
        stores.settingsFile.writeBytes(GARBAGE)

        assertThrows(SettingsUnavailable::class.java) { settings() }

        assertArrayEquals(GARBAGE, stores.settingsFile.readBytes())
    }

    @Test
    fun `an empty settings file is damage, not a first start`() {
        confirmNever()
        stores.settingsFile.writeBytes(byteArrayOf())

        assertEquals(AppSettings(), settings())

        assertEquals(0L, copies().single().length())
        assertTrue(state().settingsWereReset)
        assertTrue(state().purgeSuspended)
    }

    @Test
    fun `an empty phone state file is damage`() {
        stores.phoneStateFile.writeBytes(byteArrayOf())

        assertTrue(state().phoneStateWasReset)
        assertTrue(state().appLock)
    }

    @Test
    fun `a settings file cut short anywhere is damage`() {
        runBlocking { stores.settings.update { it.copy(theme = Theme.DARK) } }
        // A later write adds keys, which must not end up behind the mark of a whole file.
        runBlocking { stores.settings.update { it.copy(signature = Signature("made-up words"), showTags = false) } }
        stores.close()
        val whole = stores.settingsFile.readBytes()

        val readAsWhole =
            whole.indices.filter { length ->
                stores.damaged.deleteRecursively()
                stores.settingsFile.writeBytes(whole.copyOf(length))
                stores.restart()
                settings()
                copies().isEmpty()
            }

        assertEquals(emptyList<Int>(), readAsWhole)
    }

    @Test
    fun `the same damaged file is kept once however often it is read`() {
        stores.phoneStateFile.mkdirs()
        stores.settingsFile.writeBytes(GARBAGE)

        repeat(3) { assertThrows(SettingsUnavailable::class.java) { settings() } }

        assertArrayEquals(GARBAGE, copies().single().readBytes())
    }

    @Test
    fun `two files set aside at once each get a folder`() {
        val folder = DamagedFolder(stores.damaged)
        val files = listOf("one", "two").map { temporary.newFile(it) }

        runBlocking {
            repeat(ROUNDS) { round ->
                files.forEach { file ->
                    launch(Dispatchers.IO) {
                        val own = temporary.root.resolve("$round-${file.name}")
                        own.writeText("$round")
                        folder.keepCopy(own)
                    }
                }
            }
        }

        assertEquals(ROUNDS * files.size, copies().size)
    }

    @Test
    fun `a read error that is not damage changes nothing`() {
        stores.settingsFile.mkdirs()

        val failure = assertThrows(SettingsUnavailable::class.java) { settings() }

        assertNull(failure.cause)
        assertEquals("settings unavailable", failure.message)
        assertFalse(runBlocking { stores.settings.update { it.copy(theme = Theme.DARK) } })
        assertTrue(stores.settingsFile.isDirectory)
        assertFalse(stores.damaged.exists())
        assertFalse(state().settingsWereReset)
    }

    @Test
    fun `a damaged phone state file is kept and automatic removal waits`() {
        stores.phoneStateFile.writeBytes(GARBAGE)

        val state = state()

        assertTrue(state.purgeSuspended)
        assertTrue(state.appLock)
        assertTrue(state.phoneStateWasReset)
        assertNull(state.confirmedBinLimit)
        assertEquals(UsageConsent.NOT_ASKED, state.usageConsent)
        assertArrayEquals(GARBAGE, copies().single().readBytes())
    }

    @Test
    fun `phone state that cannot be read says so without content`() {
        stores.phoneStateFile.mkdirs()

        val failure = assertThrows(PhoneStateUnavailable::class.java) { state() }

        assertNull(failure.cause)
        assertFalse(runBlocking { stores.phoneState.update { it.copy(lastSeenMs = 1) } })
    }
}
