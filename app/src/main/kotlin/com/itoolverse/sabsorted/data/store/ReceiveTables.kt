// What the receive path asks of Android's provider, apart so that the rest is tested on the JVM.

package com.itoolverse.sabsorted.data.store

import android.content.ContentValues
import android.content.Context
import android.provider.Telephony
import androidx.core.net.toUri
import com.itoolverse.sabsorted.data.model.MessageKind

/** Each call may throw. */
internal interface ReceiveTables {
    /** The table of the messages of [kind]. */
    fun messages(kind: MessageKind): RowSource

    /** The addresses of one picture message. */
    fun addresses(mmsId: Long): RowSource

    /** How many rows of [selection] were changed. */
    fun setSeen(
        kind: MessageKind,
        seen: Boolean,
        selection: String,
    ): Int

    /** The new id, or 0 when the store refused the message. */
    fun insert(sms: NewSms): Long
}

internal class AndroidReceiveTables(
    context: Context,
) : ReceiveTables {
    private val resolver = context.applicationContext.contentResolver

    // The one way a received SMS is written. Told that access is there, so that it tries without asking: a
    // store that refuses answers with an address that ends in 0.
    private val writer =
        AndroidMessageStore(
            context,
            object : SmsAccess {
                override fun isReady() = true
            },
        )

    private fun uriOf(kind: MessageKind) = if (kind == MessageKind.SMS) SMS_URI else MMS_URI

    override fun messages(kind: MessageKind) = resolver.source(uriOf(kind))

    override fun addresses(mmsId: Long) = resolver.source("content://mms/$mmsId/addr".toUri())

    override fun setSeen(
        kind: MessageKind,
        seen: Boolean,
        selection: String,
    ): Int {
        val values = ContentValues().apply { put(Telephony.Sms.SEEN, if (seen) 1 else 0) }
        return resolver.update(uriOf(kind), values, selection, null)
    }

    override fun insert(sms: NewSms): Long = writer.insertIncoming(sms)
}
