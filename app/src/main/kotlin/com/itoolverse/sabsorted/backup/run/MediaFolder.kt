package com.itoolverse.sabsorted.backup.run

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import java.io.InputStream
import java.io.OutputStream

private const val PENDING = 3

/** Documents/SabSorted through the media store, which shows an app only the files it made itself. */
@RequiresApi(Build.VERSION_CODES.Q)
@Suppress("TooManyFunctions") // One for each thing done with a file.
internal class MediaFolder(
    private val resolver: ContentResolver,
) : FolderFiles {
    private val columns =
        arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.IS_PENDING,
        )
    private val collection: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val path = "${Environment.DIRECTORY_DOCUMENTS}/$FOLDER_NAME/"

    override fun isReady() = Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED

    // Pending: no other app sees it until it was read back.
    override fun create(name: String): PlacedFile? {
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, MIME_TYPE)
                put(MediaStore.MediaColumns.RELATIVE_PATH, path)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        val uri = resolver.insert(collection, values) ?: return null
        return PlacedFile(uri.toString(), nameOf(uri) ?: name)
    }

    override fun write(uri: String): OutputStream? = resolver.syncedStream(uri.toUri())

    override fun open(uri: String): InputStream? = resolver.openInputStream(uri.toUri())

    // A row that was not measured yet says 0, which is no size of a backup.
    override fun sizeOf(uri: String): Long? = query(uri.toUri()) { it.getLong(2) }?.firstOrNull()?.takeIf { it > 0 }

    override fun publish(file: PlacedFile): PlacedFile? {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        val uri = file.uri.toUri()
        if (resolver.update(uri, values, null, null) != 1) return null
        return PlacedFile(file.uri, nameOf(uri) ?: file.name)
    }

    override fun remove(
        uri: String,
        name: String,
    ): Boolean {
        val found = uri.toUri()
        // A failed query says nothing. A row under another name was renamed, or is another file: left alone.
        val rows = query(found) { it.getString(1) } ?: return false
        return rows.firstOrNull() != name || resolver.delete(found, null, null) > 0
    }

    override fun isAbsent(uri: String) = isReady() && query(uri.toUri()) { it.getString(1) }?.isEmpty() == true

    override fun list(): List<Listed>? =
        query(collection, "${MediaStore.MediaColumns.RELATIVE_PATH}=?", arrayOf(path)) {
            val uri = ContentUris.withAppendedId(collection, it.getLong(0))
            Listed(FoundFile(uri.toString(), it.getString(1).orEmpty(), it.getInt(PENDING) == 1), it.getLong(2))
        }?.filter { isBackupName(it.file.name) }

    private fun nameOf(uri: Uri) = query(uri) { it.getString(1) }?.firstOrNull()

    // Our own pending files are asked for too, as a run that died leaves one.
    @Suppress("DEPRECATION") // The only way on Android 10.
    private fun <T> query(
        uri: Uri,
        selection: String? = null,
        arguments: Array<String>? = null,
        read: (Cursor) -> T,
    ): List<T>? {
        val extras =
            Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arguments)
            }
        val asked =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                extras.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                uri
            } else {
                MediaStore.setIncludePending(uri)
            }
        return resolver.query(asked, columns, extras, null)?.use { cursor ->
            buildList { while (cursor.moveToNext()) add(read(cursor)) }
        }
    }
}
