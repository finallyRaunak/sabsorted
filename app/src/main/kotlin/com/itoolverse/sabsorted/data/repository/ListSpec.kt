// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.decisions.Effect
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.Category

internal val SHOWING = setOf(MessagePlace.INBOX, MessagePlace.ARCHIVE)

/** What a list has to know of a message of the store. */
internal enum class Need {
    /** Read it whole: the list may show it. */
    READ,

    /** The row says enough: it only settles which of Inbox and Archive its chat is under. */
    SIDE,
    SKIP,
}

private val MessageDecisionRow.hides get() = binAt != null || archivedAt != null || markedSpamAt != null

/** Which messages a list is made of. [listPlace] is set for a list of chats. */
internal class ListSpec private constructor(
    val places: Set<MessagePlace>,
    val listPlace: MessagePlace? = null,
    val category: Category? = null,
    val chatKey: String? = null,
    val starred: Boolean = false,
) {
    /** The inbox's All, which checks every row that hides against the text of its message. */
    val isAllInbox get() = listPlace == MessagePlace.INBOX && category == null

    /** A list of hidden messages, which is not shown as empty when nothing can say what is hidden. */
    val isHiddenPlace get() = listPlace != null && listPlace != MessagePlace.INBOX

    val isBin get() = listPlace == MessagePlace.BIN

    fun holds(message: ShownMessage) =
        message.place in places &&
            (chatKey == null || message.chatKey == chatKey) &&
            (!starred || message.isStarred)

    /**
     * [row] counts for the message of [stub], and [effect] is where it says that message is. A row is trusted to
     * leave a message out only when the thread of both is known and, with it, agrees.
     *
     * A row that hides its message can be of a message that no longer fits it, which is then shown. The inbox's
     * All reads all of these. A chat reads those of its own, and so do Archive and the tabs where
     * [mayMoveChat] says that such a message can still change where its chat is.
     */
    fun needs(
        stub: MessageStub,
        row: MessageRow?,
        effect: Effect?,
        note: MessageDecisionRow?,
        mayMoveChat: (MessageRow) -> Boolean,
    ): Need =
        when {
            starred -> if (note?.starredAt != null) Need.READ else Need.SKIP
            row == null || effect == null || isDoubtful(stub, row, effect, note) -> Need.READ
            chatKey != null && row.chatKey != chatKey -> Need.SKIP
            effect.placement !in places -> ofHidden(row, mayMoveChat)
            isSideOnly(row, effect) -> Need.SIDE
            else -> Need.READ
        }

    private fun ofHidden(
        row: MessageRow,
        mayMoveChat: (MessageRow) -> Boolean,
    ) = if (places == SHOWING && (chatKey != null || mayMoveChat(row))) Need.READ else Need.SKIP

    private fun isDoubtful(
        stub: MessageStub,
        row: MessageRow,
        effect: Effect,
        note: MessageDecisionRow?,
    ) = row.threadId == null ||
        stub.threadId == null ||
        (note != null && note.exactPrint != row.exactPrint) ||
        // A row and a note can both be of an earlier message with this id, date, box and thread.
        (note?.hides == true && effect.placement !in places) ||
        (isAllInbox && effect.placement != MessagePlace.INBOX)

    // Only ever said of a message in the inbox, so that a wrong row can only keep a chat out of Archive.
    private fun isSideOnly(
        row: MessageRow,
        effect: Effect,
    ): Boolean {
        val isOfTab = category == null || (row.ruleCategory != null && effect.category == category)
        // A tab of Archive can show a chat with a message that is not archived itself.
        val isNeverShown = if (category == null) listPlace == MessagePlace.ARCHIVE else !isOfTab
        return listPlace != null && effect.placement == MessagePlace.INBOX && isNeverShown
    }

    companion object {
        fun chats(
            place: MessagePlace,
            category: Category?,
        ) = ListSpec(if (place in SHOWING) SHOWING else setOf(place), listPlace = place, category = category)

        fun chat(chatKey: String) = ListSpec(SHOWING, chatKey = chatKey)

        fun starred() = ListSpec(MessagePlace.entries.toSet() - MessagePlace.BIN, starred = true)
    }
}
