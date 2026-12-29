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
    /**
     * Returns once the whole of [file] is on disk here. Throws [IOException] otherwise. A file kept before is
     * not copied again: a damaged file that cannot be replaced is found again at every read.
     */
    fun keepCopy(file: File) {
        folder.mkdirs()
        val kept = copyOf(file)
        if (kept != null) {
            // The process may have ended before the copy was on disk.
            sync(kept)
        } else {
            makeCopy(file)
        }
    }

    private fun copyOf(file: File): File? {
        val content = file.readBytes()
        return folder
            .listFiles()
            .orEmpty()
            .map { File(it, file.name) }
            .firstOrNull { it.isFile && it.readBytes().contentEquals(content) }
    }

    private fun makeCopy(file: File) {
        val numbered = newFolder()
        val copy = File(numbered, file.name)
        var complete = false
        try {
            FileInputStream(file).use { from ->
                FileOutputStream(copy).use { to ->
                    from.copyTo(to)
                    to.fd.sync()
                }
            }
            sync(copy)
            complete = true
        } finally {
            // Only what this call made: part of a copy is no use and takes room.
            if (!complete) {
                copy.delete()
                numbered.delete()
            }
        }
    }

    /** The first number that is free. Another file may be on its way here at the same moment. */
    fun newFolder(): File {
        folder.mkdirs()
        var number = 1
        while (true) {
            val numbered = File(folder, "$number")
            if (numbered.mkdir()) return numbered
            if (!numbered.exists()) throw IOException("no folder for a damaged file")
            number++
        }
    }

    /** A new name is on disk only once the folder that holds it is (DATA-38). */
    private fun sync(copy: File) {
        listOfNotNull(copy, copy.parentFile, folder, folder.absoluteFile.parentFile).forEach { path ->
            FileChannel.open(path.toPath(), StandardOpenOption.READ).use { it.force(true) }
        }
    }
}
