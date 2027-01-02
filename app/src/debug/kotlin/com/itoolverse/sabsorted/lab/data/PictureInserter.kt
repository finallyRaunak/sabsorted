// A made-up picture message: its row, its addresses, a text part and a small picture.

package com.itoolverse.sabsorted.lab.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.provider.Telephony
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import com.itoolverse.sabsorted.lab.insertRow
import java.io.ByteArrayOutputStream
import kotlin.random.Random

private const val MMS_INBOX = 1
private const val MMS_SENT = 2
private const val RETRIEVED = 132
private const val SEND_REQUEST = 128
private const val MMS_VERSION = 18
private const val UTF8 = 106
private const val FROM = 137
private const val TO = 151
private const val OWN = "insert-address-token"
private const val PICTURE_SIDE = 16
private const val SECOND_MS = 1_000L
private const val PICTURE_AFTER = 2

internal class PictureInserter(
    private val context: Context,
    /** Of the picture. Above 0 it is random bytes of that size, and a layout and a second text come with it. */
    private val bytes: Int = 0,
) {
    private val resolver = context.contentResolver
    private val picture = if (bytes > 0) Random(bytes).nextBytes(bytes) else madeUpPicture()

    /** Returns the message as "m12", or null when the store refused it. */
    fun insert(message: Filled): String? {
        val values =
            ContentValues().apply {
                put("m_type", if (message.incoming) RETRIEVED else SEND_REQUEST)
                put("msg_box", if (message.incoming) MMS_INBOX else MMS_SENT)
                put("v", MMS_VERSION)
                put("ct_t", "application/vnd.wap.multipart.related")
                put("date", message.dateMs / SECOND_MS)
                put("read", 1)
                put("seen", 1)
                val people = listOfNotNull(message.address, message.alsoTo).toSet()
                put("thread_id", Telephony.Threads.getOrCreateThreadId(context, people))
            }
        val id = insertRow { resolver.insert(Telephony.Mms.CONTENT_URI, values) }
        if (id <= 0) return null
        address(id, if (message.incoming) message.address else OWN, FROM)
        address(id, if (message.incoming) OWN else message.address, TO)
        message.alsoTo?.let { address(id, it, TO) }
        textPart(id, message.body)
        if (bytes > 0) layoutAndCaption(id)
        picturePart(id)
        return "m$id"
    }

    private fun address(
        id: Long,
        address: String,
        type: Int,
    ) {
        val values =
            ContentValues().apply {
                put("address", address)
                put("type", type)
                put("charset", UTF8)
            }
        check(insertRow { resolver.insert("content://mms/$id/addr".toUri(), values) } > 0)
    }

    private fun textPart(
        id: Long,
        text: String,
    ) {
        val values =
            ContentValues().apply {
                put("seq", 0)
                put("ct", "text/plain")
                put("chset", UTF8)
                put("text", text)
            }
        check(insertRow { resolver.insert("content://mms/$id/part".toUri(), values) } > 0)
    }

    private fun picturePart(id: Long) {
        val values =
            ContentValues().apply {
                put("seq", if (bytes > 0) PICTURE_AFTER else 1)
                put("ct", "image/png")
                put("cl", "made-up.png")
            }
        val part = checkNotNull(resolver.insert("content://mms/$id/part".toUri(), values))
        checkNotNull(resolver.openOutputStream(part)).use { it.write(picture) }
    }

    /** A layout, first in every other message and between the parts in the rest, and a second text at the end. */
    private fun layoutAndCaption(id: Long) {
        listOf(
            Triple("application/smil", if (id % 2 == 0L) -1 else 1, "<smil/>"),
            Triple("text/plain", PICTURE_AFTER + 1, "made up second text"),
        ).forEach { (type, seq, text) ->
            val values =
                ContentValues().apply {
                    put("seq", seq)
                    put("ct", type)
                    put("chset", UTF8)
                    put("text", text)
                }
            check(insertRow { resolver.insert("content://mms/$id/part".toUri(), values) } > 0)
        }
    }

    private fun madeUpPicture(): ByteArray {
        val bitmap = createBitmap(PICTURE_SIDE, PICTURE_SIDE)
        bitmap.eraseColor(Color.BLUE)
        val bytes = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 0, bytes)
        return bytes.toByteArray()
    }
}
