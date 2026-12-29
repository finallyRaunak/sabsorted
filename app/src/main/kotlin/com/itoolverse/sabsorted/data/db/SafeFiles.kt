// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The few things done with files here, each on disk when it returns (DATA-38). Open, so that a test can stop
// the process at any one of them.

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.settings.DamagedFolder
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

open class SafeFiles {
    /** The whole of [file], or what it held before: written beside it, flushed, renamed, folder flushed. */
    fun replace(
        file: File,
        text: String,
    ) {
        val temporary = File(file.path + ".tmp")
        write(temporary, text)
        rename(temporary, file)
        sync(folderOf(file))
    }

    /** A new folder in [damaged], with its name on disk. */
    fun numberedFolder(damaged: File): File {
        val numbered = newFolder(damaged)
        sync(damaged)
        sync(folderOf(damaged))
        return numbered
    }

    fun folderOf(file: File): File = checkNotNull(file.absoluteFile.parentFile)

    protected open fun newFolder(damaged: File): File = DamagedFolder(damaged).newFolder()

    protected open fun write(
        file: File,
        text: String,
    ) {
        FileOutputStream(file).use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
    }

    protected open fun rename(
        from: File,
        to: File,
    ) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    /** Never over another file: throws when [to] is there. */
    open fun move(
        from: File,
        to: File,
    ) {
        Files.move(from.toPath(), to.toPath())
    }

    /** Does nothing when there is no [file]. Throws [IOException] when it stays. */
    open fun delete(file: File) {
        Files.deleteIfExists(file.toPath())
    }

    open fun sync(path: File) {
        FileChannel.open(path.toPath(), StandardOpenOption.READ).use { it.force(true) }
    }
}
