package com.itoolverse.sabsorted.messaging.mms

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.InputStream

// Read with this app's rights, they would give away what the app that asks may not read itself.
private val OF_MESSAGES = setOf("sms", "mms", "mms-sms", "telephony", "contacts", "com.android.contacts")

internal fun isAnothers(
    scheme: String?,
    authority: String?,
    own: String,
): Boolean {
    // Without the user a provider is asked for.
    val provider = authority?.substringAfterLast('@') ?: return false
    return scheme == ContentResolver.SCHEME_CONTENT && !provider.startsWith(own) && provider !in OF_MESSAGES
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

    private val isForeign = isAnothers(uri.scheme, uri.authority, this.context.packageName)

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

    // What another app throws is its own, and could name the file.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun <T> ask(question: () -> T): T? =
        try {
            if (isForeign) question() else null
        } catch (e: Exception) {
            null
        }
}
