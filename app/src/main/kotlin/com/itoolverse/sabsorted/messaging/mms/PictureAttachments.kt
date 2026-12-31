// The files of a draft: copied in once, at attaching, and from then on the copy is what counts, whatever becomes
// of what was picked.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.messaging.send.Attached
import com.itoolverse.sabsorted.messaging.send.Drafts
import com.itoolverse.sabsorted.messaging.send.SendRecords
import com.itoolverse.sabsorted.messaging.send.Sender
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream

/** A picture that is made smaller may be large as picked; beyond this it is not copied at all. */
private const val MAX_SOURCE_BYTES = 64L * 1024 * 1024
private const val MAX_FILES = 10
private const val MILLIS_IN_SECOND = 1_000L
private const val PREVIEW_ID = "preview"

/** What the person picked or another app shared. [type] and [name] are claims. */
interface Picked {
    val type: String?
    val name: String?

    /** Null when it is gone or may not be read. */
    fun open(): InputStream?
}

sealed interface AttachEnd {
    data class Added(
        val file: String,
        /** The file may still say where it was made. */
        val hasPlace: Boolean = false,
    ) : AttachEnd

    /** Too large to send as it is, and not a picture that can be made smaller. */
    data class TooLarge(
        val limitBytes: Long,
    ) : AttachEnd

    data class TooMany(
        val limit: Int,
    ) : AttachEnd

    data object Unreadable : AttachEnd

    data object NotSaved : AttachEnd
}

sealed interface Preview {
    /** [messageBytes] of the whole message, of [limitBytes] at most. */
    class Ready(
        val items: List<PreviewItem>,
        val messageBytes: Int,
        val limitBytes: Int,
    ) : Preview

    class Refused(
        val reason: PictureRefusal,
    ) : Preview
}

private class Chat(
    val key: String,
    val recipients: List<String>,
    val threadIds: Set<Long>,
)

@Suppress("LongParameterList") // Each is one thing from outside.
class PictureAttachments(
    databases: DatabaseAccess,
    private val sender: Sender,
    private val files: SendFiles,
    private val composer: PictureCompose,
    private val limits: CarrierLimits,
    private val choices: suspend () -> PictureChoices,
    private val clock: () -> Long,
    private val io: CoroutineDispatcher,
) {
    private val records = SendRecords(databases)

    /**
     * [subId] is the chat's SIM, null when none is settled. [recipients] is kept for a chat with no message.
     * [threadIds] are the threads of the chat, as for [Drafts.open]: a draft of another app that names no address
     * is found by them alone, and is what the file goes into.
     */
    suspend fun attach(
        chatKey: String,
        recipients: List<String>,
        picked: Picked,
        subId: Int?,
        threadIds: Set<Long>,
    ): AttachEnd =
        withContext(io) {
            val name = files.newName(ATTACHMENT_PREFIX)
            try {
                copyAndAdd(name, Chat(chatKey, recipients, threadIds), picked, subId)
            } finally {
                files.made(name)
            }
        }

    @Suppress("ReturnCount") // One for each way of not being taken.
    private suspend fun copyAndAdd(
        name: String,
        chat: Chat,
        picked: Picked,
        subId: Int?,
    ): AttachEnd {
        when (copy(name, picked)) {
            Copied.TOO_LARGE -> return AttachEnd.TooLarge(largest(picked, subId))
            Copied.FAILED -> return AttachEnd.Unreadable
            Copied.NOT_WRITTEN -> return AttachEnd.NotSaved
            Copied.WHOLE -> Unit
        }
        val size = files.size(name)
        val type = typeOf(headOf(files, name), orNull { picked.type })
        var one = Attachment(name, type, safeName(orNull { picked.name }).orEmpty())
        // A still picture is written anew without its data; any other file goes as it is, but for this.
        val hasPlace = !one.isStill && size in 1..limitFor(subId) && stripPlace(files.file(name))
        if (hasPlace) one = Attachment(name, type, one.label, mayHoldPlace = true)
        val limit = limitFor(subId).toLong()
        val refusal =
            when {
                size <= 0 -> AttachEnd.Unreadable
                !one.isStill && size > limit -> AttachEnd.TooLarge(limit)
                else -> add(chat.key, chat.recipients, chat.threadIds, one)
            }
        if (refusal != null) files.delete(name)
        return refusal ?: AttachEnd.Added(name, hasPlace)
    }

    // Never copied to its end, so its bytes cannot say what it is: the claim is taken for the answer alone.
    private suspend fun largest(
        picked: Picked,
        subId: Int?,
    ): Long {
        val isPicture = orNull { picked.type }?.startsWith("image/") == true
        return if (isPicture) MAX_SOURCE_BYTES else limitFor(subId).toLong()
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Another app's answer; it could name the file.
    private fun copy(
        name: String,
        picked: Picked,
    ): Copied =
        try {
            picked.open()?.use { files.copy(name, it, MAX_SOURCE_BYTES) } ?: Copied.FAILED
        } catch (e: Exception) {
            Copied.FAILED
        }

    /** Null when added. */
    private suspend fun add(
        chatKey: String,
        recipients: List<String>,
        threadIds: Set<Long>,
        one: Attachment,
    ): AttachEnd? =
        sender.lock.withLock {
            val end =
                orNull {
                    sender.drafts.attach(chatKey, recipients, threadIds) { held ->
                        val all = attachmentsOf(held)
                        if (all.size >= MAX_FILES) null else storedAttachments(all + one)
                    }
                }
            when (end) {
                Attached.SAVED -> null
                Attached.FULL -> AttachEnd.TooMany(MAX_FILES)
                else -> AttachEnd.NotSaved
            }
        }

    /** False when it could not be taken out of the draft. */
    suspend fun remove(
        chatKey: String,
        file: String,
    ): Boolean =
        withContext(io) {
            sender.lock.withLock {
                // A send may have taken the draft, and with it the file, since the tap.
                var isTaken = false
                val saved =
                    records.change { dao ->
                        val draft = dao.draft(chatKey) ?: return@change Unit
                        val all = attachmentsOf(draft.attachmentFiles)
                        isTaken = all.any { it.file == file }
                        val kept = storedAttachments(all.filterNot { it.file == file })
                        if (kept == null && draft.body.isEmpty()) {
                            dao.deleteDraft(chatKey)
                        } else {
                            dao.putDraft(
                                DraftRow(chatKey, draft.recipients, draft.body, kept, draft.simSlot, clock()),
                            )
                        }
                    }
                if (saved != null && isTaken) {
                    sender.drafts.refiled(chatKey)
                    files.delete(file)
                }
                saved != null
            }
        }

    /** Null when the draft cannot be read. */
    suspend fun attachments(chatKey: String): List<Attachment>? =
        withContext(io) {
            records.read { dao -> attachmentsOf(dao.draft(chatKey)?.attachmentFiles) }
        }

    /** The files of the draft as they would be sent to [recipients] now. */
    suspend fun preview(
        chatKey: String,
        recipients: List<String>,
        subId: Int,
    ): Preview? =
        withContext(io) {
            val draft = records.read { it.draft(chatKey) } ?: return@withContext null
            val limit = limitFor(subId)
            val attached = attachmentsOf(draft.attachmentFiles)
            when (
                val made =
                    composer.compose(
                        PREVIEW_ID,
                        recipients,
                        draft.body,
                        attached,
                        limit,
                        clock() / MILLIS_IN_SECOND,
                    )
            ) {
                is Composition.Made -> Preview.Ready(made.items, made.pdu.size, limit)
                is Composition.Refused -> Preview.Refused(made.reason)
            }
        }

    private suspend fun limitFor(subId: Int?): Int {
        val network = subId?.let(limits::of) ?: PictureLimits()
        return network.withLimit(orNull { choices() }?.limitKb)
    }
}
