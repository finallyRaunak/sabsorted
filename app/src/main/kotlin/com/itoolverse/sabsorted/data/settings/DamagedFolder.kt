// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.settings

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/** Where damaged files are kept, each in a numbered folder of its own. The app never deletes one (DATA-39). */
internal class DamagedFolder(
    private val folder: File,
) {
    /** Returns once the whole of [file] and its new place are on disk. Throws [IOException] otherwise. */
    fun keepCopy(file: File) {
        folder.mkdirs()
        val numbered = generateSequence(1) { it + 1 }.map { File(folder, "$it") }.first { !it.exists() }
        if (!numbered.mkdir()) throw IOException("no folder for a damaged file")
        val copy = File(numbered, file.name)
        var complete = false
        try {
            FileInputStream(file).use { from ->
                FileOutputStream(copy).use { to ->
                    from.copyTo(to)
                    to.fd.sync()
                }
            }
            // A new name is on disk only once the folder that holds it is (DATA-38).
            listOfNotNull(numbered, folder, folder.absoluteFile.parentFile).forEach(::syncFolder)
            complete = true
        } finally {
            // Only what this call made: part of a copy is no use and takes room.
            if (!complete) {
                copy.delete()
                numbered.delete()
            }
        }
    }

    private fun syncFolder(folder: File) {
        FileChannel.open(folder.toPath(), StandardOpenOption.READ).use { it.force(true) }
    }
}
