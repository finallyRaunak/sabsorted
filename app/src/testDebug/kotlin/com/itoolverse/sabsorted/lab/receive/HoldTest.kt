// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class HoldTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val directory by lazy { File(folder.root, "incoming_hold") }
    private val file by lazy { File(folder.root, "reserve") }

    private fun reserve() = ReserveFile(file).apply { prepare() }

    private val message = sms("क्षि 😀 made up \uD800", arrivedAt = NOW)

    private fun assertSame(held: HeldSms) {
        assertEquals(message.sender, held.sms.sender)
        assertEquals(message.body, held.sms.body)
        assertEquals(message.arrivedAt, held.sms.arrivedAt)
        assertEquals(message.sentAt, held.sms.sentAt)
        assertEquals(message.subId, held.sms.subId)
    }

    @Test
    fun `a held file comes back as written, with its marks`() {
        assertTrue(HeldFiles(directory).write(message))
        val files = HeldFiles(directory)
        assertSame(files.complete().single())

        files.markTried(files.complete().single())
        files.markAlerted(files.complete().single())

        val marked = files.complete().single()
        assertTrue(marked.tried && marked.alerted)
        assertSame(marked)
        files.delete(marked)
        assertTrue(files.complete().isEmpty())
    }

    @Test
    fun `a torn held file is never read as complete`() {
        HeldFiles(directory).write(message)
        val written = directory.listFiles()!!.single()
        val bytes = written.readBytes()

        (0 until bytes.size).forEach { length ->
            written.writeBytes(bytes.copyOf(length))
            assertTrue("cut at $length", HeldFiles(directory).complete().isEmpty())
        }
        // All there but never renamed.
        written.writeBytes(bytes)
        written.renameTo(File(directory, written.nameWithoutExtension + ".tmp"))
        assertTrue(HeldFiles(directory).complete().isEmpty())
    }

    @Test
    fun `a file that cannot be written says so`() {
        directory.writeText("in the way")

        assertFalse(HeldFiles(directory).write(message))
    }

    @Test
    fun `the reserve is made in full and keeps its size`() {
        val reserve = reserve()
        assertEquals(256 * 1024L, file.length())

        assertTrue(reserve.put(message))
        assertTrue(reserve.put(message))
        reserve.prepare()

        assertEquals(256 * 1024L, file.length())
        assertEquals(2, ReserveFile(file).complete().size)
        assertSame(reserve.complete().first())
    }

    @Test
    fun `a reserve entry is marked and freed in place`() {
        val reserve = reserve()
        reserve.put(message)
        reserve.put(sms("another", arrivedAt = NOW + 1))

        reserve.markTried(reserve.complete().first())
        reserve.markAlerted(reserve.complete().first())
        assertTrue(reserve.complete().first().let { it.tried && it.alerted })

        reserve.free(reserve.complete().first())

        assertEquals(
            "another",
            reserve
                .complete()
                .single()
                .sms.body,
        )
        assertEquals(256 * 1024L, file.length())
    }

    @Test
    fun `a torn reserve place is never read as complete and is used again`() {
        val reserve = reserve()
        reserve.put(message)
        val end = file.readBytes().indexOfLast { it != 0.toByte() }
        RandomAccessFile(file, "rw").use {
            it.seek(end - 10L)
            it.write(ByteArray(11))
        }

        assertTrue(reserve.complete().isEmpty())
        assertTrue(reserve.put(message))
        assertSame(reserve.complete().single())
    }

    @Test
    fun `a long message takes several places, and a full reserve says no`() {
        val reserve = reserve()
        val long = sms("क".repeat(10_000), arrivedAt = NOW)

        var kept = 0
        while (reserve.put(long)) kept++

        assertEquals(12, kept)
        assertEquals(List(12) { long.body }, reserve.complete().map { it.sms.body })
        assertTrue(reserve.put(message))
    }

    @Test
    fun `a reserve only partly made still takes what fits`() {
        file.writeBytes(ByteArray(10_000))

        assertTrue(ReserveFile(file).put(message))
        assertTrue(ReserveFile(file).put(message))
        assertFalse(ReserveFile(file).put(message))
    }

    @Test
    fun `a late mark cannot fall on another message`() {
        val reserve = reserve()
        reserve.put(message)
        val gone = reserve.complete().single()
        reserve.free(gone)
        reserve.put(sms("another", arrivedAt = NOW + 1))

        reserve.markAlerted(gone)

        assertFalse(reserve.complete().single().alerted)

        val files = HeldFiles(directory)
        files.write(message)
        val file = files.complete().single()
        files.delete(file)
        files.markAlerted(file)
        assertEquals(0, directory.listFiles()!!.size)
    }

    @Test
    fun `a reserve never prepared takes nothing`() {
        assertFalse(ReserveFile(file).put(message))
        assertFalse(file.exists())
    }
}
