package com.itoolverse.sabsorted.backup.run

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

private val COLUMNS =
    arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_SIZE,
        Document.COLUMN_MIME_TYPE,
    )
private const val ID = 0
private const val NAME = 1
private const val SIZE = 2
private const val TYPE = 3

private const val RIGHTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

/** A folder the person picked, through Android's document picker. [tree] is null while none was picked. */
@Suppress("TooManyFunctions", "ReturnCount") // One for each thing done with a document, and each may find it gone.
internal class PickedFolder(
    context: Context,
    private val tree: () -> String?,
) : FolderFiles {
    private val context = context.applicationContext
    private val resolver: ContentResolver = this.context.contentResolver

    val isPicked get() = tree() != null

    fun take(picked: String): Boolean =
        runCatching { resolver.takePersistableUriPermission(picked.toUri(), RIGHTS) }.isSuccess

    override fun isReady() = runCatching { folder() != null }.getOrDefault(false)

    // The folder backups are in, made when Documents itself was picked. Null when it is gone or not ours to write.
    private fun folder(): Uri? {
        val picked = tree()?.toUri() ?: return null
        val held = resolver.persistedUriPermissions.any { it.uri == picked && it.isWritePermission }
        if (!held) return null
        val rootId = DocumentsContract.getTreeDocumentId(picked)
        val root = DocumentsContract.buildDocumentUriUsingTree(picked, rootId)
        val isThere = query(root) { true }?.isNotEmpty() == true
        return when {
            !isThere -> null
            !isDocumentsRoot(rootId) -> root
            else -> ownFolderIn(picked, root)
        }
    }

    private fun ownFolderIn(
        picked: Uri,
        root: Uri,
    ): Uri? {
        val children = children(picked, root) ?: return null
        val own = children.firstOrNull { it.name == FOLDER_NAME && it.isFolder }
        return own?.uri ?: DocumentsContract.createDocument(resolver, root, Document.MIME_TYPE_DIR, FOLDER_NAME)
    }

    private class Child(
        val uri: Uri,
        val name: String,
        val size: Long?,
        val isFolder: Boolean,
    )

    private fun children(
        picked: Uri,
        folder: Uri,
        isWholeOnly: Boolean = false,
    ): List<Child>? {
        val id = DocumentsContract.getDocumentId(folder)
        return query(DocumentsContract.buildChildDocumentsUriUsingTree(picked, id), isWholeOnly) {
            Child(
                DocumentsContract.buildDocumentUriUsingTree(picked, it.getString(ID)),
                it.getString(NAME).orEmpty(),
                if (it.isNull(SIZE)) null else it.getLong(SIZE),
                it.getString(TYPE) == Document.MIME_TYPE_DIR,
            )
        }
    }

    private fun <T> query(
        uri: Uri,
        isWholeOnly: Boolean = false,
        read: (Cursor) -> T,
    ): List<T>? =
        resolver.query(uri, COLUMNS, null, null, null)?.use { cursor ->
            // A provider that is still filling its answer, or failed at it, has not given the whole of it.
            val extras = cursor.extras
            val isWhole =
                !extras.getBoolean(DocumentsContract.EXTRA_LOADING) &&
                    extras.getString(DocumentsContract.EXTRA_ERROR) == null
            if (isWhole || !isWholeOnly) buildList { while (cursor.moveToNext()) add(read(cursor)) } else null
        }

    override fun create(name: String): PlacedFile? {
        val folder = folder() ?: return null
        val file = DocumentsContract.createDocument(resolver, folder, MIME_TYPE, name) ?: return null
        val given = query(file) { it.getString(NAME) }?.firstOrNull() ?: name
        return PlacedFile(file.toString(), given)
    }

    override fun write(uri: String): OutputStream? = resolver.syncedStream(uri.toUri())

    override fun open(uri: String): InputStream? = resolver.openInputStream(uri.toUri())

    override fun sizeOf(uri: String): Long? =
        query(uri.toUri()) { if (it.isNull(SIZE)) null else it.getLong(SIZE) }?.firstOrNull()?.takeIf { it > 0 }

    // A provider may rename a file as it is written, or have lost it.
    override fun publish(file: PlacedFile): PlacedFile? {
        val named = query(file.uri.toUri()) { it.getString(NAME) }?.firstOrNull()
        return named?.let { PlacedFile(file.uri, it) }
    }

    // Without the right to it the query or the delete throws, and the record is kept.
    override fun remove(
        uri: String,
        name: String,
    ): Boolean {
        val file = uri.toUri()
        return try {
            val found = query(file) { it.getString(NAME) }
            when {
                found == null -> isGone(uri) { listingBeside(file) }
                found.firstOrNull() != name -> true
                else -> DocumentsContract.deleteDocument(resolver, file)
            }
        } catch (ignored: FileNotFoundException) {
            true
        }
    }

    // A provider answers nothing for a document that is gone, as it does when it fails. Only the listing of the
    // folder in use tells, and only for a file of the same tree.
    private fun listingBeside(file: Uri): List<String>? {
        val picked = tree()?.toUri() ?: return null
        val isSameTree = DocumentsContract.getTreeDocumentId(file) == DocumentsContract.getTreeDocumentId(picked)
        if (!isSameTree || file.authority != picked.authority) return null
        val folder = folder() ?: return null
        return children(picked, folder, isWholeOnly = true)?.map { it.uri.toString() }
    }

    // Only the listing of the folder in use tells.
    override fun isAbsent(uri: String) = listingBeside(uri.toUri())?.let { uri !in it } == true

    override fun list(): List<Listed>? {
        val picked = tree()?.toUri() ?: return null
        val folder = folder() ?: return null
        return children(picked, folder)
            ?.filter { !it.isFolder && isBackupName(it.name) }
            ?.map { Listed(FoundFile(it.uri.toString(), it.name), it.size) }
    }

    fun isHere(uri: String) = DocumentsContract.isDocumentUri(context, uri.toUri())
}
