package com.itoolverse.sabsorted.messaging.mms

import java.io.File
import java.io.IOException

/** The private files of fetches and answers, told by name. A name holds ids of ours and nothing of a message. */
interface MmsFiles {
    /** 0 when there is none. */
    fun size(name: String): Long

    /** Null when there is none or it cannot be read. */
    fun read(name: String): ByteArray?

    fun write(
        name: String,
        bytes: ByteArray,
    ): Boolean

    /** True when there is none afterwards. */
    fun delete(name: String): Boolean

    /** The names that start with [prefix]. */
    fun named(prefix: String): List<String>
}

/** [MmsFiles] in [folder], which is in app storage and not in the cache. */
class FolderMmsFiles(
    private val folder: File,
) : MmsFiles {
    override fun size(name: String): Long = File(folder, name).length()

    override fun read(name: String): ByteArray? =
        try {
            File(folder, name).takeIf { it.isFile }?.readBytes()
        } catch (ignored: IOException) {
            null
        }

    override fun write(
        name: String,
        bytes: ByteArray,
    ): Boolean =
        try {
            folder.mkdirs()
            File(folder, name).writeBytes(bytes)
            true
        } catch (ignored: IOException) {
            false
        }

    override fun delete(name: String): Boolean = File(folder, name).let { it.delete() || !it.exists() }

    override fun named(prefix: String): List<String> = folder.list().orEmpty().filter { it.startsWith(prefix) }
}
