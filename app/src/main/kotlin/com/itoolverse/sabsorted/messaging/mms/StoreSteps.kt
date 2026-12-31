// What is done with a fetched file: writing the message (step 5), and what follows it (step 6).

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.FetchedContent
import com.itoolverse.sabsorted.data.store.NoticeOrigin
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.WaitingNotice
import com.itoolverse.sabsorted.data.user.AckState
import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import java.util.UUID

private const val MILLIS_IN_SECOND = 1_000L
private const val ERROR_STORE = "store"

private const val FETCH_PREFIX = "f"

internal fun fetchFiles(operationId: Long) = "$FETCH_PREFIX$operationId-"

@Suppress("TooManyFunctions", "ReturnCount") // One for each step; each stops where nothing is known or written.
internal class StoreSteps(
    private val parts: DownloadParts,
    private val records: DownloadRecords,
    private val acknowledge: Acknowledge,
) {
    private val writer = FetchedWriter(parts.store)
    private val alerts = DownloadAlerts(parts)

    fun notices(): List<WaitingNotice>? = (parts.store.notices() as? StoreAnswer.Rows)?.value

    /** True when the message of [download] is in the inbox already; it is then finished. */
    suspend fun isWritten(
        download: Download,
        notice: WaitingNotice?,
    ): Boolean {
        val writeId = download.row.writeId ?: return false
        // With no answer nothing is known, and nothing is done.
        val rows = (parts.store.written(writeId) as? StoreAnswer.Rows)?.value ?: return true
        val inbox = rows.firstOrNull { it.isInbox } ?: return false
        finish(download, notice, inbox.id)
        return true
    }

    /** The file that can be written: a whole one of any attempt, the newest first, or else one that may be cut. */
    fun best(
        download: Download,
        allowCut: Boolean,
    ): MmsRead.Retrieved? {
        val prefix = fetchFiles(download.id)
        val names = parts.files.named(prefix).sortedByDescending { it.removePrefix(prefix).toIntOrNull() ?: 0 }
        var cut: MmsRead.Retrieved? = null
        for (name in names) {
            val isReported = download.row.isReported && name == download.row.pduFile
            when (val file = parts.files.fetched(name, isReported)) {
                is FetchedFile.Whole -> return file.read
                is FetchedFile.Cut -> cut = cut ?: file.read
                else -> Unit
            }
        }
        return cut.takeIf { allowCut }
    }

    /** No more is fetched by itself. A file that may be cut is written first, as it is all there is. */
    suspend fun giveUp(
        download: Download,
        notice: WaitingNotice,
        state: DownloadState,
    ) {
        val file = best(download, allowCut = true)
        if (file != null) {
            write(download, notice, file)
            return
        }
        val after =
            download.change(state, operation = {
                copy(state = OperationState.WAITING, updatedAt = parts.clock(), nextTryAt = null)
            })
        records.save(download, after)
    }

    suspend fun write(
        download: Download,
        notice: WaitingNotice?,
        read: MmsRead.Retrieved,
    ) {
        val writeId = download.row.writeId ?: UUID.randomUUID().toString()
        var current = records.save(download, download.change(row = { copy(writeId = writeId) })) ?: return
        val content = contentOfFile(download, notice, read)
        val told = toldOf(content, notice)
        val id =
            writer.write(content, writeId, notice?.isSeen == true) { draft ->
                records.save(current, current.change(row = { copy(newProviderId = draft) }))?.let { current = it }
            }
        if (id != null) {
            finish(current, notice, id, told)
            return
        }
        // The alert first, as in [finish].
        val hasSounded = notice != null && alerts.unsaved(current, notice, told)
        val unsaved = later(current) ?: return
        if (hasSounded) records.save(unsaved, unsaved.change(row = { copy(codeAlerted = true) }))
    }

    private fun toldOf(
        content: FetchedContent,
        notice: WaitingNotice?,
    ): Told {
        val body = content.parts.filter { it.contentType == "text/plain" }.joinToString("") { it.text.orEmpty() }
        return Told(
            content.sender,
            body.ifEmpty { content.subject.orEmpty() }.ifEmpty { null },
            content.subId,
            notice?.dateMs ?: (content.dateSeconds * MILLIS_IN_SECOND),
            content.sentAtSeconds?.times(MILLIS_IN_SECOND),
            wholeOf(content),
        )
    }

    // As the store would give it back: who it is from and to is all that its chat is made of.
    private fun wholeOf(content: FetchedContent) =
        StoredMessage(
            ref = MessageRef(MessageKind.MMS, 0),
            box = MessageBox.INBOX,
            parties =
                listOfNotNull(content.sender?.let { Party(PartyRole.FROM, it) }) +
                    content.to.map { Party(PartyRole.TO, it) } +
                    content.cc.map { Party(PartyRole.CC, it) },
            body = "",
            dateMs = 0,
            dateSentMs = null,
            isRead = false,
            subId = content.subId,
            threadId = null,
        )

    private suspend fun contentOfFile(
        download: Download,
        notice: WaitingNotice?,
        read: MmsRead.Retrieved,
    ) = contentOf(
        read,
        notice,
        download.row.simSubId,
        parts.clock() / MILLIS_IN_SECOND,
        parts.ownNumbers(),
        NoticeOrigin(download.row.transactionId, download.row.contentLocation),
    )

    /** Something of the store is left to do: tried again on a growing delay, and nothing is fetched. */
    private suspend fun later(download: Download): Download? {
        val now = parts.clock()
        // Expired and gone may not become unsaved (the states' rules), so they keep theirs while tried again.
        val isOver = download.state == DownloadState.MMS_EXPIRED || download.state == DownloadState.MMS_GONE
        val state = if (isOver) download.state else DownloadState.MMS_UNSAVED
        val isAgain = download.operation.errorCode == ERROR_STORE
        val after =
            download.change(state, operation = {
                copy(
                    state = OperationState.WAITING,
                    updatedAt = now,
                    nextTryAt = now + if (isAgain) nextDelayMs(this) else delayMs(1),
                    errorCode = ERROR_STORE,
                )
            })
        return records.save(download, after)
    }

    /**
     * Step 6, for the complete message at [newId]. A code does not wait: the alert comes first, also where the
     * message cannot be read, from what was [written] or is in the fetched file. The person's notes move after
     * it, and only the notice's delete waits for them.
     */
    private suspend fun finish(
        download: Download,
        notice: WaitingNotice?,
        newId: Long,
        written: Told? = null,
    ) {
        val ref = MessageRef(MessageKind.MMS, newId)
        val message = (parts.messages.read(listOf(ref)) as? StoreAnswer.Rows)?.value?.singleOrNull()
        val told =
            message?.let {
                val body = it.body.ifEmpty { it.subject.orEmpty() }.ifEmpty { null }
                Told(it.sender, body, it.subId, it.dateMs, it.dateSentMs, it)
            } ?: written
                // After a restart there is only the fetched file to tell from.
                ?: best(download, allowCut = true)?.let { toldOf(contentOfFile(download, notice, it), notice) }
        // The alert first: what follows may wait long for user.db and the writer lock.
        val hasSounded = told != null && alerts.stored(download, notice, ref, told)
        val after = download.change(row = { copy(newProviderId = newId, codeAlerted = codeAlerted || hasSounded) })
        val current = records.save(download, after) ?: return
        // A death before this leaves the notice and the person's notes on it, and all of this is done again.
        val isMoved = message != null && (notice == null || parts.moveNotes(notice.id, notice.dateMs, message))
        if (!isMoved) {
            later(current)
            return
        }
        if (notice != null && !parts.store.deleteNotice(notice)) {
            later(current)
            return
        }
        ready(current, ref)
    }

    private suspend fun ready(
        download: Download,
        ref: MessageRef,
    ) {
        removeFiles(download)
        val after =
            download.change(
                DownloadState.MMS_READY,
                // The notice is gone, and Android may give its id to another.
                row = { copy(providerId = -operationId, pduFile = null, ackState = AckState.DUE) },
                operation = {
                    copy(state = OperationState.RUNNING, updatedAt = parts.clock(), nextTryAt = null, errorCode = null)
                },
            )
        val saved = records.save(download, after) ?: return
        parts.stored(ref)
        acknowledge.due(saved)
    }

    // Every attempt's grant is taken back, written or not.
    private fun removeFiles(download: Download) {
        val prefix = fetchFiles(download.id)
        val asked = (1..download.operation.attempts).map { prefix + it }
        (asked + parts.files.named(prefix)).distinct().forEach {
            parts.port.release(it)
            parts.files.delete(it)
        }
    }

    /** Removes files that no download waits for: Android may write one late and tell nothing of it. */
    fun sweep(open: Collection<Download>) {
        val prefixes = open.map { fetchFiles(it.id) }
        parts.files.named(FETCH_PREFIX).filterNot { name -> prefixes.any(name::startsWith) }.forEach {
            parts.port.release(it)
            parts.files.delete(it)
        }
    }

    /**
     * Ends a download whose message is not to be written: its hidden rows, files and records go. False when
     * something could not be removed.
     */
    suspend fun retire(download: Download): Boolean {
        val writeId = download.row.writeId
        if (writeId != null) {
            val rows = (parts.store.written(writeId) as? StoreAnswer.Rows)?.value ?: return false
            if (!rows.filterNot { it.isInbox }.all { parts.store.deleteDraft(it.id, writeId) }) return false
        }
        removeFiles(download)
        return records.remove(download)
    }
}
