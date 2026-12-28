// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime

private val TIME = LocalDateTime.of(2026, 12, 28, 9, 5)
private val SMALL = Argon2Settings(memoryKib = 64, iterations = 1, lanes = 1)

class BackupRunTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val key = BackupKey.create("made up passphrase", SMALL)
    private val out = ByteArrayOutputStream()
    private var published = false
    private var deleted = false

    private val log by lazy { LabLog(File(folder.root, "events.csv"), elapsedNanos = { 1 }, pid = { 2 }) }

    private fun target(read: () -> ByteArray = out::toByteArray) =
        NewBackup(
            name = "x",
            output = { out },
            input = { ByteArrayInputStream(read()) },
            publish = { published = true },
            delete = { deleted = true },
        )

    private val content = MadeUpContent(count = 200, attachmentBytes = 300 * 1024, nowMillis = 1_800_000_000_000)

    @Test
    fun `a backup is written, checked and only then published`() {
        runBackup(target(), key, "0.1.0", content, log)

        val records = log.read()
        assertEquals(listOf(LabStep.WRITTEN, LabStep.VERIFIED), records.map { it.step })
        assertEquals(listOf(201L, 201L), records.map { it.id })
        assertEquals(records[0].value, records[1].value)
        assertTrue(published && !deleted)
        // The attachment does not compress.
        assertTrue(out.size() > 300 * 1024)
    }

    @Test
    fun `a file that does not check is removed`() {
        assertThrows(BackupException::class.java) {
            runBackup(target { out.toByteArray().copyOf(out.size() - 1) }, key, "0.1.0", content, log)
        }

        assertTrue(deleted && !published)
        assertEquals(listOf(LabStep.WRITTEN), log.read().map { it.step })
    }

    @Test
    fun `the name is the local time and never one in use`() {
        val base = "sabsorted-backup-2026-12-28-0905"

        assertEquals("$base.ssbak", backupName(TIME) { false })
        assertEquals("$base-3.ssbak", backupName(TIME) { it == "$base.ssbak" || it == "$base-2.ssbak" })
    }

    @Test
    fun `a plain file is never written over`() {
        val first = plainBackup(folder.root, TIME)
        first.output().use { it.write(1) }
        val second = plainBackup(folder.root, TIME)
        second.output().use { it.write(2) }

        assertEquals("sabsorted-backup-2026-12-28-0905-2.ssbak", second.name)
        assertEquals(1, File(folder.root, first.name).readBytes().single().toInt())
        second.delete()
        assertEquals(listOf(first.name), folder.root.list()?.toList())
    }

    @Test
    fun `found files are our names only, newest first`() {
        val names =
            listOf(
                "sabsorted-backup-2026-12-28-0905.ssbak",
                "other.ssbak",
                "sabsorted-backup-2026-12-28-0905.ssbak.tmp",
                "sabsorted-backup-2026-12-29-0000 (1).ssbak",
            )

        assertEquals(listOf(names[3], names[0]), newestFirst(names) { it })
    }

    @Test
    fun `the tenth backup of a minute is newer than the ninth, and older than the next minute's`() {
        val minute = "sabsorted-backup-2026-12-28-0905"
        val names =
            listOf("$minute.ssbak") + (2..12).map { "$minute-$it.ssbak" } +
                "sabsorted-backup-2026-12-28-0906.ssbak"

        assertEquals(names.reversed(), newestFirst(names.shuffled()) { it })
    }

    private val documents = "primary:Documents"
    private val own = "primary:Documents/SabSorted"
    private val name = "sabsorted-backup-2026-12-28-0905.ssbak"
    private val tree =
        mapOf(
            documents to listOf(TreeEntry("SabSorted", own, isFolder = true), TreeEntry("a.txt", "a", false)),
            own to listOf(TreeEntry(name, "$own/$name", isFolder = false)),
        )

    @Test
    fun `Documents and the folder itself are one place to write, to look and to name`() {
        for (picked in listOf(documents, own)) {
            val folder = PickedFolder(picked) { tree[it].orEmpty() }

            assertEquals(own, folder.id)
            assertEquals(listOf(name), folder.backups().map { it.name })
            assertEquals("sabsorted-backup-2026-12-28-0905-2.ssbak", folder.freeName(TIME))
        }
    }

    @Test
    fun `any other folder stands for itself, and a file of our name is no folder`() {
        val other = mapOf("primary:X" to listOf(TreeEntry("SabSorted", "primary:X/SabSorted", isFolder = false)))

        assertEquals("primary:X", PickedFolder("primary:X") { other[it].orEmpty() }.id)
    }

    @Test
    fun `Android 8 names Documents and what is in it after its own root`() {
        assertEquals(1L, pickedKind("home:"))
        assertEquals(2L, pickedKind("home:SabSorted"))
        assertEquals(0L, pickedKind("home:Other"))
    }

    @Test
    fun `the picked folder is logged as a number`() {
        assertEquals(1L, pickedKind(documents))
        assertEquals(2L, pickedKind(own))
        for (id in listOf("primary:Download", "primary:", "1234-ABCD:Documents", "primary:Documents/Other")) {
            assertEquals(0L, pickedKind(id))
        }
    }

    @Test
    fun `the stored key set reads back`() {
        val read = readKeySet(keySet(key))

        assertEquals(key.settings, read.settings)
        assertTrue(key.salt.contentEquals(read.salt) && key.bytes.contentEquals(read.bytes))
    }
}
