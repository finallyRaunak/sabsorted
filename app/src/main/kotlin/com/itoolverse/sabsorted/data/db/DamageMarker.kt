// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Moving a damaged database out of the way, so that it can be finished after the process ends half way
// (DATA-39).

package com.itoolverse.sabsorted.data.db

import java.io.File

/** Where SQLite keeps what belongs to a database, beside it. */
private val BESIDE = listOf("-journal", "-wal", "-shm")

/** The database and the files SQLite keeps beside it. */
internal fun databaseFiles(database: File): List<File> = listOf(database) + BESIDE.map { File(database.path + it) }

/**
 * The marker beside [database] names the numbered folder in [damaged] that its files are moving to. While
 * [pending] is true, no database may be opened at this path. Nothing is ever removed or written over.
 */
internal class DamageMarker(
    private val database: File,
    private val damaged: File,
    private val files: SafeFiles,
) {
    private val marker = File(database.path + ".setaside")

    fun pending() = marker.exists()

    /**
     * Moves the database and what is beside it into one folder, or finishes an earlier move. [told] records
     * that the person has to hear of it; when it returns false the marker stays, to be tried again.
     */
    suspend fun setAside(told: suspend () -> Boolean): Boolean {
        var folder = named() ?: mark()
        val there = databaseFiles(database).filter { it.exists() }
        // Something of that name was kept there before: it stays, and these go to a folder of their own.
        if (there.any { File(folder, it.name).exists() }) folder = mark()
        there.forEach { files.move(it, File(folder, it.name)) }
        files.sync(folder)
        files.sync(files.folderOf(database))
        if (!told()) return false
        files.delete(marker)
        files.sync(files.folderOf(marker))
        return true
    }

    private fun mark(): File {
        val folder = files.numberedFolder(damaged)
        var written = false
        try {
            files.replace(marker, folder.name)
            written = true
        } finally {
            // Or each try on a full disk would leave one more empty folder.
            if (!written && named() != folder) files.delete(folder)
        }
        return folder
    }

    private fun named(): File? {
        val number = if (marker.exists()) marker.readText().toIntOrNull() else null
        return number?.let { File(damaged, "$it") }?.takeIf { it.isDirectory }
    }
}
