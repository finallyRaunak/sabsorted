package com.itoolverse.sabsorted.messaging.mms

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.itoolverse.sabsorted.messaging.send.isAttachable
import java.io.InputStream

/** Asks [question] only where [address] may be read; null otherwise, and where it throws. */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // What another app throws could name the file.
internal fun <T> askedOf(
    address: String,
    ownPackage: String,
    question: () -> T,
): T? =
    try {
        if (isAttachable(address, ownPackage)) question() else null
    } catch (e: Exception) {
        null
    }

/**
 * [Picked] for an address another app or the picker gave. Only a `content:` address of another app is read, and
 * none of messages or contacts: a path, or such an address, would have the app send what is private.
 */
class AndroidPicked(
    context: Context,
    private val uri: Uri,
) : Picked {
    private val context = context.applicationContext

    override val type: String? get() = ask { context.contentResolver.getType(uri) }

    override val name: String?
        get() =
            ask {
                val columns = arrayOf(OpenableColumns.DISPLAY_NAME)
                context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }

    override fun open(): InputStream? = ask { context.contentResolver.openInputStream(uri) }

    private fun <T> ask(question: () -> T): T? = askedOf(uri.toString(), context.packageName, question)
}
