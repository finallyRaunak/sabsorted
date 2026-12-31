// What receiving a picture message asks of Android's provider, apart so that the rest is tested on the JVM.

package com.itoolverse.sabsorted.data.store

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import androidx.core.net.toUri

private const val THREADS = "content://mms-sms/conversations?simple=true"
private const val CANONICAL_ADDRESS = "content://mms-sms/canonical-address/"

/** Each call may throw. */
internal interface PictureTables {
    /** The table of picture messages. */
    fun messages(): RowSource

    fun addresses(mmsId: Long): RowSource

    /** The new id in the inbox, or 0 when the store refused the row. */
    fun insertNotice(values: Map<String, Any>): Long

    fun insertAddress(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long

    /** The thread of a chat with this one address, made where there is none. */
    fun threadOf(address: String): Long?

    /** The address of a thread with one other party, null for any other. */
    fun addressOfThread(threadId: Long): String?
}

internal class AndroidPictureTables(
    context: Context,
) : PictureTables {
    private val context = context.applicationContext
    private val resolver: ContentResolver = this.context.contentResolver

    override fun messages() = resolver.source(MMS_URI)

    override fun addresses(mmsId: Long) = resolver.source(addressUri(mmsId))

    override fun insertNotice(values: Map<String, Any>): Long = insert(Telephony.Mms.Inbox.CONTENT_URI, values)

    override fun insertAddress(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long = insert(addressUri(mmsId), values)

    override fun threadOf(address: String): Long = Telephony.Threads.getOrCreateThreadId(context, setOf(address))

    override fun addressOfThread(threadId: Long): String? {
        val columns = arrayOf("_id", Telephony.Threads.RECIPIENT_IDS)
        val recipients =
            resolver.rows(THREADS.toUri(), columns, "_id=$threadId", null) { it.text(Telephony.Threads.RECIPIENT_IDS) }
        val only = recipients.singleOrNull()?.trim()?.toLongOrNull() ?: return null
        // The answer has no `_id`, so it is read from the cursor itself.
        return resolver.query("$CANONICAL_ADDRESS$only".toUri(), arrayOf("address"), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }

    private fun addressUri(mmsId: Long) = "content://mms/$mmsId/addr".toUri()

    // A refused insert answers with no address, or one that ends in 0.
    private fun insert(
        uri: Uri,
        values: Map<String, Any>,
    ): Long {
        val content = ContentValues()
        values.forEach { (column, value) ->
            when (value) {
                is Int -> content.put(column, value)
                is Long -> content.put(column, value)
                else -> content.put(column, value.toString())
            }
        }
        return resolver.insert(uri, content)?.lastPathSegment?.toLongOrNull() ?: 0
    }
}
