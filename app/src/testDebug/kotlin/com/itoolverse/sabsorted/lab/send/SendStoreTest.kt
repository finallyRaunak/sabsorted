// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SendStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "lab/send.bin") }

    @Test
    fun `everything a restart needs comes back`() {
        val long = "क".repeat(30_000)
        SendStore(file).edit {
            undoSeconds = 5
            wantDelivery = true
            drafts[NUMBER] = long
            val record = SendRecord(id = newId(9), number = NUMBER, text = "made-up", subId = 2)
            record.dateMillis = 4
            record.state = SendState.UNKNOWN
            record.reason = Reason.TIMEOUT
            record.rowId = 41
            record.owner = 12
            record.undoUntil = 13
            record.handedAt = 14
            record.boot = 3
            record.wantDelivery = true
            record.parts += PartResult(1, 1)
            record.parts += PartResult(1, 2, RESULT_ACCEPTED, DeliveryResult.PENDING)
            sends += record
        }

        val data = SendStore(file).read()

        val record = data.sends.single()
        assertEquals(listOf(5, true, long), listOf(data.undoSeconds, data.wantDelivery, data.drafts[NUMBER]))
        assertEquals(
            listOf(9L, NUMBER, "made-up", 2, 4L, SendState.UNKNOWN, Reason.TIMEOUT),
            listOf(record.id, record.number, record.text, record.subId, record.dateMillis, record.state, record.reason),
        )
        assertEquals(
            listOf(41L, 12L, 13L, 14L, 3, true, 1),
            listOf(
                record.rowId,
                record.owner,
                record.undoUntil,
                record.handedAt,
                record.boot,
                record.wantDelivery,
                record.attempt,
            ),
        )
        assertEquals(listOf(PartResult(1, 1), PartResult(1, 2, RESULT_ACCEPTED, DeliveryResult.PENDING)), record.parts)
    }

    @Test
    fun `an id is never given twice, even after clearing`() {
        val store = SendStore(file)
        val first = store.edit { newId(1_000) }
        val second = store.edit { newId(1_000) }
        store.clear()

        assertNotEquals(first, second)
        assertEquals(2_000L, store.edit { newId(2_000) })
    }

    @Test
    fun `a write that fails leaves what was there`() {
        var fail = false
        val store = SendStore(file) { if (fail) throw IOException("full") }
        store.edit { drafts[NUMBER] = "kept" }
        fail = true

        assertThrows(IOException::class.java) { store.edit { drafts[NUMBER] = "lost" } }

        assertEquals("kept", SendStore(file).read().drafts[NUMBER])
    }
}
