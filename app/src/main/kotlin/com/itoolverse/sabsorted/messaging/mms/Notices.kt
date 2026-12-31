// The notice of a picture message: saved or held as it arrives, and again when a held one is tried later.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.FoundRow
import com.itoolverse.sabsorted.data.store.Notice
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import com.itoolverse.sabsorted.messaging.mms.pdu.readMms
import com.itoolverse.sabsorted.messaging.receive.HeldFiles
import com.itoolverse.sabsorted.messaging.receive.HeldMessage
import com.itoolverse.sabsorted.messaging.receive.HeldNotices
import com.itoolverse.sabsorted.messaging.receive.ReadNotice
import com.itoolverse.sabsorted.messaging.receive.receiving

private const val MILLIS_IN_SECOND = 1_000L

/**
 * Opens no database and never throws. [pictures] and [held] are asked for inside the step that uses them, so
 * that one that fails stops no other.
 */
class Notices(
    private val pictures: () -> PictureStore,
    private val held: () -> HeldFiles,
) : NoticeReceive,
    HeldNotices {
    /** A notice is lost if it is not kept here, as the network does not give it again for sure. */
    override fun save(
        bytes: ByteArray,
        subId: Int?,
        arrivedAtMs: Long,
    ): NoticeEnd {
        val read = receiving { readMms(bytes) }
        if (read == MmsRead.Other) return NoticeEnd.NotANotice
        val notice = (read as? MmsRead.Notification)?.let { stored(it, subId, arrivedAtMs) }
        return notice?.let { inStore(it, arrivedAtMs) }
            ?: inFile(HeldMessage.Notice(bytes, notice != null, subId, arrivedAtMs), notice?.sender)
    }

    // Null when the store did not take it.
    private fun inStore(
        notice: Notice,
        arrivedAtMs: Long,
    ): NoticeEnd? {
        // Without an answer it is inserted: a double is better than a loss.
        val waiting = receiving { pictures().findNotice(notice) } as? StoreAnswer.Rows
        if (!waiting?.value.isNullOrEmpty()) {
            // The row may have been left with no sender, between its two writes.
            waiting.value.forEach { addSender(it, notice.sender) }
            return NoticeEnd.Repeat
        }
        // One that the store has not taken yet waits in a file, and gets its row and its alert from there.
        return if (isHeld(notice, arrivedAtMs)) {
            NoticeEnd.Repeat
        } else {
            val id = receiving { pictures().insertNotice(notice, arrivedAtMs) } ?: 0
            val ref = MessageRef(MessageKind.MMS, id)
            if (id > 0) NoticeEnd.Saved(ref, notice.sender, storedDate(arrivedAtMs)) else null
        }
    }

    // False when what is held cannot be told: the notice then goes on, as a double is better than a loss.
    private fun isHeld(
        notice: Notice,
        nowMs: Long,
    ): Boolean =
        receiving {
            val files = held()
            val listed = files.list()
            files.isListWhole() &&
                listed.any { file ->
                    val other = (file.message as? HeldMessage.Notice)?.takeIf { it.isReadable && !file.isStored }
                    other?.let(::noticeOf)?.isRepeatedBy(notice, nowMs / MILLIS_IN_SECOND) == true
                }
        } == true

    private fun inFile(
        message: HeldMessage.Notice,
        sender: String?,
    ): NoticeEnd {
        val fileId = receiving { held().hold(message) }
        return if (fileId == null) {
            NoticeEnd.NotKept(sender, message.isReadable)
        } else {
            NoticeEnd.Held(fileId, sender, message.isReadable)
        }
    }

    override fun read(notice: HeldMessage.Notice): ReadNotice? = noticeOf(notice)?.let { ReadNotice(it.sender) }

    override fun find(notice: HeldMessage.Notice): StoreAnswer<List<FoundRow>> {
        val read = noticeOf(notice) ?: return StoreAnswer.Failed
        val answer = receiving { pictures().findNotice(read, notice.arrivedAtMs) } ?: StoreAnswer.Failed
        return when (answer) {
            is StoreAnswer.Rows -> {
                val rows =
                    answer.value.map { id ->
                        addSender(id, read.sender)
                        val isSeen = receiving { pictures().isSeen(id) } == true
                        FoundRow(id, storedDate(notice.arrivedAtMs), isSeen)
                    }
                StoreAnswer.Rows(rows)
            }

            StoreAnswer.NoAccess -> {
                StoreAnswer.NoAccess
            }

            StoreAnswer.Failed -> {
                StoreAnswer.Failed
            }
        }
    }

    override fun insert(notice: HeldMessage.Notice): Long {
        val read = noticeOf(notice) ?: return 0
        return receiving { pictures().insertNotice(read, notice.arrivedAtMs) } ?: 0
    }

    override fun setSeen(
        id: Long,
        dateMs: Long,
    ): Boolean = receiving { pictures().setSeen(MessageRef(MessageKind.MMS, id), dateMs, true) } == true

    private fun addSender(
        id: Long,
        sender: String?,
    ) {
        if (sender != null) receiving { pictures().addSender(id, sender) }
    }

    private fun noticeOf(message: HeldMessage.Notice): Notice? =
        (receiving { readMms(message.bytes) } as? MmsRead.Notification)?.let {
            stored(it, message.subId, message.arrivedAtMs)
        }
}

private fun Notice.isRepeatedBy(
    other: Notice,
    nowSeconds: Long,
): Boolean =
    transactionId == other.transactionId &&
        contentLocation == other.contentLocation &&
        (subId == null || other.subId == null || subId == other.subId) &&
        (expiresAtSeconds ?: 0).let { it <= 0 || it >= nowSeconds }

private fun stored(
    read: MmsRead.Notification,
    subId: Int?,
    arrivedAtMs: Long,
) = Notice(
    read.transactionId,
    read.contentLocation,
    read.sender,
    read.subject,
    subId,
    read.expiry?.atSeconds(arrivedAtMs / MILLIS_IN_SECOND),
    read.size,
)

// Android keeps the date of a picture message in whole seconds.
private fun storedDate(arrivedAtMs: Long) = arrivedAtMs / MILLIS_IN_SECOND * MILLIS_IN_SECOND
