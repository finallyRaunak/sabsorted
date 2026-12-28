// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal const val FOLDER_NAME = "SabSorted"
private const val PREFIX = "sabsorted-backup-"
private const val SUFFIX = ".ssbak"
private const val MIME = "application/octet-stream"
private val NAME_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")

/**
 * A name from the phone's local time that [taken] does not know. The data model's name has minutes
 * only, so a second backup within a minute gets a number.
 */
internal fun backupName(
    time: LocalDateTime,
    taken: (String) -> Boolean,
): String {
    val base = PREFIX + NAME_TIME.format(time)
    return generateSequence(1) { it + 1 }
        .map { if (it == 1) "$base$SUFFIX" else "$base-$it$SUFFIX" }
        .first { !taken(it) }
}

/** Our backups among [files], newest first: by the time in the name, then by its number. */
internal fun <T> newestFirst(
    files: List<T>,
    name: (T) -> String,
): List<T> =
    files
        .filter { name(it).startsWith(PREFIX) && name(it).endsWith(SUFFIX) }
        .sortedWith(
            compareByDescending<T> { timeIn(name(it)) }.thenByDescending { numberIn(name(it)) },
        )

private const val TIME_LENGTH = 15 // yyyy-MM-dd-HHmm

private fun timeIn(name: String) = name.removePrefix(PREFIX).take(TIME_LENGTH)

// No number stands for the first of its minute.
private fun numberIn(name: String) =
    name
        .removeSuffix(SUFFIX)
        .removePrefix(PREFIX)
        .drop(TIME_LENGTH)
        .filter(Char::isDigit)
        .toIntOrNull() ?: 1

/** Forces the bytes to storage before it closes. */
private class SyncedOutput(
    private val file: FileOutputStream,
    private val alsoClose: () -> Unit = {},
) : FilterOutputStream(file) {
    private var closed = false

    override fun write(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ) = file.write(buffer, offset, length)

    override fun close() {
        if (closed) return
        closed = true
        try {
            file.fd.sync()
        } finally {
            file.close()
            alsoClose()
        }
    }
}

/** A new plain file in [directory], for Android 8 and 9, which need the storage permission. */
internal fun plainBackup(
    directory: File,
    time: LocalDateTime,
): NewBackup {
    directory.mkdirs()
    var name = backupName(time) { File(directory, it).exists() }
    // Creating it is what takes the name.
    while (!File(directory, name).createNewFile()) name = backupName(time) { File(directory, it).exists() }
    val file = File(directory, name)
    return NewBackup(
        name = name,
        output = { SyncedOutput(FileOutputStream(file)) },
        input = { file.inputStream() },
        publish = {},
        delete = { file.delete() },
    )
}

/** A backup that was found, and how to open it. */
class FoundBackup(
    val name: String,
    val open: () -> InputStream,
)

private fun Context.input(uri: Uri): InputStream = contentResolver.openInputStream(uri) ?: throw FileNotFoundException()

private fun Context.syncedOutput(uri: Uri): OutputStream {
    val descriptor = contentResolver.openFileDescriptor(uri, "w") ?: throw FileNotFoundException()
    return SyncedOutput(FileOutputStream(descriptor.fileDescriptor), descriptor::close)
}

internal class TreeEntry(
    val name: String,
    val id: String,
    val isFolder: Boolean,
)

/**
 * The one folder a grant stands for, to write, to look and to name: the SabSorted folder inside
 * what was picked, or else the pick itself.
 */
internal class PickedFolder(
    treeId: String,
    private val children: (String) -> List<TreeEntry>,
) {
    val id = children(treeId).firstOrNull { it.isFolder && it.name == FOLDER_NAME }?.id ?: treeId

    fun backups(): List<TreeEntry> = newestFirst(children(id).filter { !it.isFolder }) { it.name }

    fun freeName(time: LocalDateTime): String {
        val taken = children(id).map { it.name }.toSet()
        return backupName(time) { it in taken }
    }
}

/**
 * 1: Documents, 2: Documents/SabSorted, of the phone's own storage. 0: anything else. Android 8
 * names Documents and everything in it after a root of its own, `home`, however it was reached.
 */
internal fun pickedKind(treeDocumentId: String): Long =
    when (treeDocumentId) {
        "primary:Documents", "home:" -> 1
        "primary:Documents/$FOLDER_NAME", "home:$FOLDER_NAME" -> 2
        else -> 0
    }

private fun pickedFolder(
    context: Context,
    tree: Uri,
) = PickedFolder(DocumentsContract.getTreeDocumentId(tree)) { children(context, tree, it) }

/** What is in a folder of the tree. */
private fun children(
    context: Context,
    tree: Uri,
    folder: String,
): List<TreeEntry> {
    val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder)
    val columns =
        arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
    val cursor = context.contentResolver.query(uri, columns, null, null, null) ?: throw FileNotFoundException()
    return cursor.use {
        generateSequence {
            if (it.moveToNext()) {
                TreeEntry(it.getString(0), it.getString(1), it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
            } else {
                null
            }
        }.toList()
    }
}

/**
 * `Documents/SabSorted`: through MediaStore from Android 10, as a plain file before it, or the
 * folder the person has picked.
 */
object BackupFolder {
    @Suppress("DEPRECATION")
    private fun publicDirectory() =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), FOLDER_NAME)

    fun create(
        context: Context,
        time: LocalDateTime = LocalDateTime.now(),
    ): NewBackup {
        val granted = grantedTree(context)
        return when {
            granted != null -> createInTree(context, granted, time)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> createInMediaStore(context, time)
            else -> plainBackup(publicDirectory(), time)
        }
    }

    /** The picked folder, while the grant to write there holds. */
    fun grantedTree(context: Context): Uri? =
        context.contentResolver.persistedUriPermissions
            .firstOrNull { it.isWritePermission && DocumentsContract.isTreeUri(it.uri) }
            ?.uri

    private fun createInTree(
        context: Context,
        tree: Uri,
        time: LocalDateTime,
    ): NewBackup {
        val picked = pickedFolder(context, tree)
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, picked.id)
        val name = picked.freeName(time)
        // The provider renames rather than write over a file.
        val uri =
            DocumentsContract.createDocument(context.contentResolver, folder, MIME, name)
                ?: throw FileNotFoundException()
        return NewBackup(
            name = name,
            output = { context.syncedOutput(uri) },
            input = { context.input(uri) },
            publish = {},
            delete = { DocumentsContract.deleteDocument(context.contentResolver, uri) },
        )
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun createInMediaStore(
        context: Context,
        time: LocalDateTime,
    ): NewBackup {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        // Only names of this install show here; MediaStore renames rather than write over another.
        val taken = queryMediaStore(context).map { it.name }.toSet()
        val name = backupName(time) { it in taken }
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, MIME)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$FOLDER_NAME/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        val uri = resolver.insert(collection, values) ?: throw FileNotFoundException()
        return NewBackup(
            name = name,
            output = { context.syncedOutput(uri) },
            input = { context.input(uri) },
            publish = {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                check(resolver.update(uri, done, null, null) == 1)
            },
            delete = { resolver.delete(uri, null, null) },
        )
    }

    /** What the media store lets this install see. After a reinstall, files of the old one may not show. */
    fun findByMediaStore(context: Context): List<FoundBackup> = newestFirst(queryMediaStore(context)) { it.name }

    private fun queryMediaStore(context: Context): List<FoundBackup> {
        val collection = MediaStore.Files.getContentUri("external")
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
        val named = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        val cursor =
            context.contentResolver.query(collection, columns, named, arrayOf("$PREFIX%"), null)
                ?: throw FileNotFoundException()
        return cursor.use {
            generateSequence { if (it.moveToNext()) it.getLong(0) to it.getString(1) else null }
                .map { (id, name) ->
                    FoundBackup(name) { context.input(Uri.withAppendedPath(collection, id.toString())) }
                }.toList()
        }
    }

    /** Null when the folder cannot be listed, which is not the same as empty. */
    fun findByPath(): List<FoundBackup>? =
        publicDirectory().listFiles()?.let { files ->
            newestFirst(files.toList()) { it.name }.map { FoundBackup(it.name) { it.inputStream() } }
        }

    fun findInTree(
        context: Context,
        tree: Uri,
    ): List<FoundBackup> =
        pickedFolder(context, tree).backups().map {
            FoundBackup(it.name) { context.input(DocumentsContract.buildDocumentUriUsingTree(tree, it.id)) }
        }

    /** Keeps the grant of a picked folder, for later backups. */
    fun keep(
        context: Context,
        tree: Uri,
    ) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(tree, flags)
    }
}
