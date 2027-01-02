package com.itoolverse.sabsorted.backup.run

import java.io.File
import java.io.InputStream
import java.io.OutputStream

private const val SCHEME = "file:"

/** Documents/SabSorted through the file system. [allowed] asks for the storage permission. */
@Suppress("TooManyFunctions") // One for each thing done with a file.
internal class PlainFolder(
    private val folder: File,
    private val allowed: () -> Boolean,
) : FolderFiles {
    override fun isReady() = allowed() && (folder.isDirectory || folder.mkdirs()) && folder.canWrite()

    override fun create(name: String): PlacedFile? {
        val file = File(folder, name)
        // Fails when the file is there: a name is never written over.
        return if (isReady() && file.createNewFile()) PlacedFile(SCHEME + file.absolutePath, name) else null
    }

    private fun fileOf(uri: String) = File(uri.removePrefix(SCHEME))

    override fun write(uri: String): OutputStream = syncedStream(fileOf(uri))

    override fun open(uri: String): InputStream = fileOf(uri).inputStream()

    override fun sizeOf(uri: String): Long? = fileOf(uri).takeIf { it.isFile }?.length()

    override fun publish(file: PlacedFile) = file.takeIf { fileOf(it.uri).isFile }

    override fun remove(
        uri: String,
        name: String,
    ): Boolean {
        val file = fileOf(uri)
        // Without the permission a file may only seem to be gone.
        return allowed() && (!file.exists() || file.delete())
    }

    // Without the permission, or without Documents, a file may only seem to be gone.
    override fun isAbsent(uri: String): Boolean {
        val file = fileOf(uri)
        return allowed() && !file.exists() && file.parentFile?.parentFile?.isDirectory == true
    }

    override fun list(): List<Listed>? =
        folder.listFiles()?.filter { it.isFile && isBackupName(it.name) }?.map {
            Listed(FoundFile(SCHEME + it.absolutePath, it.name), it.length())
        }

    fun isHere(uri: String) = uri.startsWith(SCHEME)
}
