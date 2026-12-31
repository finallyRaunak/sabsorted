package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.store.StoreDraft
import com.itoolverse.sabsorted.messaging.send.BoxText
import com.itoolverse.sabsorted.messaging.send.SaveEnd
import com.itoolverse.sabsorted.messaging.send.SaveResult
import com.itoolverse.sabsorted.messaging.send.boxRead
import kotlinx.coroutines.runBlocking

internal const val THREAD = 7L

internal fun linesOf(body: String?) = body.orEmpty().split("\n").filter { it.isNotEmpty() }

/** What the person sees in a box: its lines and the names of its files. */
internal class View(
    val lines: List<String>,
    val files: List<String>,
    val seen: Long,
)

/** One screen of the chat with a text box, doing what is written beside [BoxText]. */
internal class RandomBox(
    private val phone: PictureWorld,
) {
    var isOpen = false
        private set
    private var body = ""
    private var seen = 0L
    private var fromStore: StoreDraft? = null
    private var files = emptyList<String>()
    private var isChanged = false

    /** The lines shown when the person last emptied the box, until that is saved. */
    var emptied = emptyList<String>()
        private set

    private val drafts get() = phone.world.sender.drafts

    fun view() = View(linesOf(body), files, seen)

    /** The process ended: what was on the screen is gone. */
    fun close() {
        isOpen = false
        isChanged = false
        emptied = emptyList()
    }

    /** The chat is opened, or what was observed is taken. The draft of another app it shows, or null. */
    @Suppress("ReturnCount") // A box with a change takes nothing, and an open that fails changes nothing.
    fun open(): String? {
        if (isOpen && isChanged) return null
        val mark = drafts.boxRead()
        val shown = runCatching { runBlocking { drafts.open(GROUP, setOf(THREAD)) } }.getOrElse { return null }
        body = shown?.body.orEmpty()
        seen = shown?.seen ?: mark
        fromStore = shown?.fromStore
        files = namesOf(shown?.files)
        isOpen = true
        return shown?.fromStore?.body
    }

    fun type(line: String) {
        if (!isOpen) return
        body = (linesOf(body) + line).joinToString("\n")
        isChanged = true
    }

    fun empty() {
        if (!isOpen || body.isEmpty()) return
        emptied = linesOf(body)
        body = ""
        isChanged = true
    }

    /** The lines that the person's clear took away, once it is saved. */
    fun save(): List<String> {
        if (!isOpen || !isChanged) return emptyList()
        val cleared = emptied
        val answer = put(isForSend = false)
        return if (answer.end == SaveEnd.SAVED) cleared else emptyList()
    }

    private fun put(isForSend: Boolean): SaveResult {
        val box = BoxText(GROUP, listOf(ASHA, RAVI), body, seen, fromStore, isForSend)
        val answer = runBlocking { drafts.save(box, drafts.boxRead()) }
        val draft = answer.draft
        when (answer.end) {
            // After "sent or cleared elsewhere" the person drops their own text for what is there.
            SaveEnd.SAVED, SaveEnd.OUTDATED -> {
                body = draft?.body ?: body.takeIf { answer.end == SaveEnd.SAVED }.orEmpty()
                seen = draft?.seen ?: answer.seen
                fromStore = draft?.fromStore.takeIf { answer.end == SaveEnd.SAVED }
                files = namesOf(draft?.files)
                isChanged = false
                emptied = emptyList()
            }

            SaveEnd.OVERTAKEN, SaveEnd.NOT_SAVED -> {}
        }
        return answer
    }

    /**
     * A tap on Send: the box is saved and [send] is given what it had seen. It answers whether the message was
     * taken. False also where the save did not answer "saved".
     */
    @Suppress("ReturnCount") // No box, or a save that did not answer "saved".
    fun tap(send: (seen: Long, tappedAt: Long) -> Boolean): Boolean {
        if (!isOpen) return false
        val before = seen
        if (put(isForSend = true).end != SaveEnd.SAVED) return false
        val tappedAt = drafts.boxRead()
        val isTaken = send(before, tappedAt)
        if (isTaken) {
            body = ""
            seen = tappedAt
            fromStore = null
            files = emptyList()
        } else {
            isChanged = true
            save()
        }
        return isTaken
    }

    private fun namesOf(stored: String?) = attachmentsOf(stored).map { it.label }
}
