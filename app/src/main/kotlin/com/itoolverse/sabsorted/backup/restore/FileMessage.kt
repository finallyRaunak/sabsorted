// A record of a file as the message it will be in Android's store, so that the same prints are made of both.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.identity.LAYOUT_TYPE
import com.itoolverse.sabsorted.data.identity.TEXT_TYPE
import com.itoolverse.sabsorted.data.identity.mimeType
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart

/** The value a file names, in whatever case it writes it. Null for a name this version does not know. */
internal inline fun <reified E : Enum<E>> named(name: String?): E? =
    enumValues<E>().firstOrNull { it.name.equals(name, ignoreCase = true) }

// Android's store does not give back a body much longer than this.
private const val MOST_BODY_CHARS = 500_000

/** [message] holds the parts that have content, and no id yet. */
internal class FileMessage(
    val record: BackupRecord.OfMessage,
    val message: StoredMessage,
) {
    val n get() = record.n

    val sendState: FileSendState?
        get() = (record as? BackupRecord.Sms)?.sendState ?: (record as? BackupRecord.Mms)?.sendState

    /** Parts the file names and does not hold. */
    val leftOut: List<FilePart> get() = (record as? BackupRecord.Mms)?.parts.orEmpty().filter { it.leftOut }

    val moreLeftOut: Int get() = (record as? BackupRecord.Mms)?.moreLeftOut ?: 0

    /** An SMS the store would take and not give back. */
    val isTooLong: Boolean get() = record is BackupRecord.Sms && record.body.length > MOST_BODY_CHARS

    override fun toString() = "FileMessage($n)"
}

/** A part whose content is kept as text in the store. */
internal fun isTextual(type: String): Boolean {
    val mime = mimeType(StoredPart(0, type, null, 0, null))
    return mime == TEXT_TYPE || mime == LAYOUT_TYPE
}

internal fun boxOf(box: FileBox) =
    when (box) {
        FileBox.INBOX -> MessageBox.INBOX
        FileBox.SENT -> MessageBox.SENT
        FileBox.FAILED -> MessageBox.FAILED
    }
