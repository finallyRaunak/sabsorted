package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.store.StoreDraft

/**
 * Text put into a draft that no box put there: given back, shared from another app, or moved here with its chat.
 * A box that has not shown it would write over it. Used under the send lock.
 */
internal class Unshown {
    private class Change(
        val number: Long,
        val text: String,
        val isBefore: Boolean,
        /** The draft of another app that [text] is a copy of. */
        val from: StoreDraft?,
    )

    private val changes = HashMap<String, MutableList<Change>>()

    fun add(
        chatKey: String,
        number: Long,
        text: String,
        isBefore: Boolean,
        from: StoreDraft? = null,
    ) {
        changes.getOrPut(chatKey) { mutableListOf() } += Change(number, text, isBefore, from)
    }

    fun remove(chatKey: String) {
        changes.remove(chatKey)
    }

    fun isNewerThan(
        chatKey: String,
        seen: Long,
    ) = (changes[chatKey]?.last()?.number ?: 0) > seen

    /** The text of [box], with what it has not shown added again. */
    fun addedTo(box: BoxText): String =
        changes[box.chatKey]
            .orEmpty()
            .filter { it.number > box.seen && !box.holds(it.from) }
            .fold(box.body) { text, change ->
                if (change.isBefore) joined(change.text, text) else joined(text, change.text)
            }
}
