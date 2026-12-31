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
import com.itoolverse.sabsorted.messaging.receive.HeldFile
import com.itoolverse.sabsorted.messaging.receive.HeldFiles
import com.itoolverse.sabsorted.messaging.receive.HeldMessage
import com.itoolverse.sabsorted.messaging.receive.HeldNotices
import com.itoolverse.sabsorted.messaging.receive.ReadNotice
import com.itoolverse.sabsorted.messaging.receive.receiving

private const val MILLIS_IN_SECOND = 1_000L

/** A notice that was announced before. [ref] is null for one held in a file. */
class AnnouncedNotice(
    val ref: MessageRef?,
)

/**
 * Opens no database and never throws. [pictures] and [held] are asked for inside the step that uses them, so
 * that one that fails stops no other.
 */
@Suppress("TooManyFunctions") // Those of its two interfaces, the second announcement, and what they share.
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

    /**
     * Where the notice of these bytes has arrived already: held in a file, waiting in the store, or fetched into
     * a message dated [sinceMs] or later. Null when nowhere, and when a look-up failed. A row left with no sender
     * gets it.
     */
    fun findAnnounced(
        bytes: ByteArray,
        subId: Int?,
        sinceMs: Long,
        nowMs: Long,
    ): AnnouncedNotice? {
        val read = receiving { readMms(bytes) } as? MmsRead.Notification
        val notice = read?.let { stored(it, subId, nowMs) }
        // The files are asked first: they become rows.
        val isInFile =
            isHeld {
                val held = it.message as? HeldMessage.Notice
                held != null &&
                    ((held.subId == subId && held.bytes.contentEquals(bytes)) || isSame(held, notice, nowMs))
            }
        return when {
            isInFile -> AnnouncedNotice(null)
            notice == null -> null
            else -> rowOf(notice, sinceMs)
        }
    }

    private fun rowOf(
        notice: Notice,
        sinceMs: Long,
    ): AnnouncedNotice? {
        val waiting = (receiving { pictures().findNotice(notice) } as? StoreAnswer.Rows)?.value.orEmpty()
        waiting.forEach { addSender(it, notice.sender) }
        val id =
            waiting.firstOrNull()
                ?: (receiving { pictures().findArrived(notice, sinceMs) } as? StoreAnswer.Rows)?.value?.firstOrNull()
        return id?.let { AnnouncedNotice(MessageRef(MessageKind.MMS, it)) }
    }

    private fun isSame(
        held: HeldMessage.Notice,
        notice: Notice?,
        nowMs: Long,
    ): Boolean {
        val other = notice?.takeIf { held.isReadable }?.let { noticeOf(held) }
        return other != null && other.isRepeatedBy(notice, nowMs / MILLIS_IN_SECOND)
    }

    private fun isHeld(isIt: (HeldFile) -> Boolean): Boolean = receiving { held().list().any(isIt) } == true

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
        return if (isWaitingInFile(notice, arrivedAtMs)) {
            NoticeEnd.Repeat
        } else {
            val id = receiving { pictures().insertNotice(notice, arrivedAtMs) } ?: 0
            val ref = MessageRef(MessageKind.MMS, id)
            if (id > 0) NoticeEnd.Saved(ref, notice.sender, storedDate(arrivedAtMs)) else null
        }
    }

    // False when what is held cannot be told: the notice then goes on, as a double is better than a loss.
    private fun isWaitingInFile(
        notice: Notice,
        nowMs: Long,
    ): Boolean =
        receiving {
            val files = held()
            val listed = files.list()
            files.isListWhole() && listed.any { !it.isStored && isSame(it, notice, nowMs) }
        } == true

    private fun isSame(
        file: HeldFile,
        notice: Notice,
        nowMs: Long,
    ) = (file.message as? HeldMessage.Notice)?.let { isSame(it, notice, nowMs) } == true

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
