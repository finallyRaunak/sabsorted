package com.itoolverse.sabsorted.backup.run

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.itoolverse.sabsorted.data.user.BackupFileRow
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Documents is reached by the storage permission before Android 10, and a picked folder never is. */
internal fun isStoragePermissionNeeded(
    sdk: Int,
    isPicked: Boolean,
    isAllowed: Boolean,
): Boolean = sdk < Build.VERSION_CODES.Q && !isPicked && !isAllowed

/**
 * [BackupPlaces] over Android. New files go to the picked folder when there is one; a file made earlier is found
 * by its own address, wherever it is. Nothing here throws, except that reading and writing a stream may.
 */
@Suppress("TooManyFunctions") // One for each thing done with a file.
class AndroidBackupPlaces(
    context: Context,
    /** The address of the picked folder, null for Documents. Asked off the main thread. */
    pickedFolder: () -> String?,
) : BackupPlaces {
    private val context = context.applicationContext
    private val picked = PickedFolder(this.context, pickedFolder)

    @Suppress("DEPRECATION") // The only way to Documents before Android 10.
    private val plain =
        PlainFolder(
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), FOLDER_NAME),
            ::isStorageAllowed,
        )

    private val documents: FolderFiles =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaFolder(this.context.contentResolver) else plain

    private val current: FolderFiles get() = if (picked.isPicked) picked else documents

    private fun isStorageAllowed() =
        context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    // By the shape of the address: a file stays where it was made when another folder is picked.
    private fun of(uri: String): FolderFiles =
        when {
            plain.isHere(uri) -> plain
            picked.isHere(uri) -> picked
            else -> documents
        }

    override fun isReady() = quietly { current.isReady() } == true

    // Where it cannot be told whether a folder was picked, that is not what is said to be wrong.
    override fun needsPermission() =
        isStoragePermissionNeeded(Build.VERSION.SDK_INT, quietly { picked.isPicked } != false, isStorageAllowed())

    override fun create(name: String) = quietly { current.create(name) }

    override fun write(uri: String): OutputStream? = of(uri).write(uri)

    override fun open(uri: String): InputStream? = of(uri).open(uri)

    override fun publish(file: PlacedFile) = quietly { of(file.uri).publish(file) }

    override fun remove(record: BackupFileRow): Boolean =
        quietly {
            val uri = record.uri
            if (uri != null) {
                of(uri).remove(uri, record.name)
            } else {
                // The app died between making the file and saving its address: only an empty one is taken.
                val listed = current.list()
                val empty = listed?.filter { it.file.name == record.name && it.size == 0L }
                empty != null && empty.all { current.remove(it.file.uri, it.file.name) }
            }
        } == true

    override fun sizeOf(uri: String): Long? = quietly { of(uri).sizeOf(uri) }

    override fun isGone(record: BackupFileRow): Boolean =
        record.uri?.let { uri -> quietly { of(uri).isAbsent(uri) } } == true

    // After a reinstall the media store hides what the removed app had made, so the person is asked for the folder.
    override fun find(): FoundFiles {
        val files = quietly { current.list() }
        val isPicked = quietly { picked.isPicked } == true
        val isAll = files != null && (isPicked || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
        return FoundFiles(files.orEmpty().map { it.file }, needsFolder = !isAll)
    }

    // A picked folder may be on a card or in a cloud, whose room Android does not tell.
    override fun freeBytes(): Long? =
        quietly {
            if (picked.isPicked) null else StatFs(Environment.getExternalStorageDirectory().path).availableBytes
        }

    override fun useFolder(tree: String) = picked.take(tree)

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message would name the file.
    private fun <T> quietly(work: () -> T): T? =
        try {
            work()
        } catch (refused: Exception) {
            null
        }
}
