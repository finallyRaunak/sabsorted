// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What screens and later parts of the app see of the data. A screen depends on these alone.

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.Tag
import com.itoolverse.sabsorted.parser.Warning
import kotlinx.coroutines.flow.Flow
import java.time.YearMonth

/** [category] is null while the message is not sorted: it still shows, without a tag. */
@Suppress("LongParameterList") // One value for each thing a row shows.
class ShownMessage(
    val ref: MessageRef,
    val chatKey: String,
    val sender: String?,
    val body: String,
    val listDateMs: Long,
    val box: MessageBox,
    val isRead: Boolean,
    val place: MessagePlace,
    val category: Category?,
    val reason: Reason?,
    val tags: List<Tag>,
    val warnings: Set<Warning>,
    val isStarred: Boolean,
) {
    override fun toString() = "ShownMessage(${ref.kind}, ${ref.id})"
}

/** [newest] is the newest message of the list asked for. */
class ShownChat(
    val chatKey: String,
    val newest: ShownMessage,
    val isPinned: Boolean,
) {
    override fun toString() = "ShownChat(content hidden)"
}

/** Reads a list a page at a time. Not for use from two threads at once. */
interface Pager<T> {
    /** At most [limit] more, empty at the end. Throws [ListUnavailable] when nothing could be read. */
    suspend fun next(limit: Int): List<T>
}

/** The list could not be read. An empty list is never shown in its place. */
class ListUnavailable : Exception("list unavailable")

sealed interface ImportProgress {
    data object NotStarted : ImportProgress

    /** [total] is how many messages the store held at the start. */
    data class Running(
        val done: Int,
        val total: Int,
    ) : ImportProgress

    data class Paused(
        val done: Int,
        val total: Int,
    ) : ImportProgress

    data object Finished : ImportProgress
}

interface MessageRepository {
    /** Chats in [place], newest first. [category] narrows to one tab; null is All. */
    fun chats(
        place: MessagePlace,
        category: Category? = null,
    ): Pager<ShownChat>

    /** The messages of one chat that are in the inbox or archive, newest first. */
    fun chat(chatKey: String): Pager<ShownMessage>

    fun starred(): Pager<ShownMessage>

    /** Emits whenever a list read before may have changed. */
    fun changes(): Flow<Unit>

    val importProgress: Flow<ImportProgress>
}

enum class DecisionOutcome {
    DONE,

    /** The message is no longer there, or is another one now. Nothing was changed. */
    MESSAGE_CHANGED,

    /** A message or chat without a sender cannot have a rule. */
    NO_SENDER,

    /** user.db cannot be written now. Nothing was changed. */
    UNAVAILABLE,
}

/** Everything the person decides. Each call is saved in user.db before it returns [DecisionOutcome.DONE]. */
@Suppress("TooManyFunctions") // One for each decision a person can make.
interface DecisionRepository {
    suspend fun setStarred(
        ref: MessageRef,
        starred: Boolean,
    ): DecisionOutcome

    /** [alsoFuture] also stores a choice for messages of this sender that arrive later. */
    suspend fun moveTo(
        ref: MessageRef,
        category: Category,
        alsoFuture: Boolean,
    ): DecisionOutcome

    suspend fun setArchived(
        chatKey: String,
        archived: Boolean,
    ): DecisionOutcome

    suspend fun moveToBin(refs: List<MessageRef>): DecisionOutcome

    suspend fun takeOutOfBin(refs: List<MessageRef>): DecisionOutcome

    /** Marks the chat's messages that hold no code and, except in a group, makes a sender rule. */
    suspend fun markSpam(chatKey: String): DecisionOutcome

    suspend fun undoMarkSpam(chatKey: String): DecisionOutcome

    suspend fun notSpam(refs: List<MessageRef>): DecisionOutcome

    /** Blocking removes trust and the other way round. */
    suspend fun setOnList(
        senderKey: String,
        list: SenderList,
        listed: Boolean,
    ): DecisionOutcome

    suspend fun setGroupMuted(
        chatKey: String,
        muted: Boolean,
    ): DecisionOutcome

    suspend fun setPinned(
        chatKey: String,
        pinned: Boolean,
    ): DecisionOutcome

    suspend fun addWordRule(words: List<String>): DecisionOutcome

    suspend fun removeSpamRule(id: Long): DecisionOutcome

    /** The keys on [list] now. */
    fun listed(list: SenderList): Flow<List<String>>
}

/** [complete] is false while old messages are still being read in. */
class SearchPage(
    val messages: List<ShownMessage>,
    val next: SearchPosition?,
    val complete: Boolean,
)

data class SearchPosition(
    val listDateMs: Long,
    val rowId: Long,
)

data class SearchFilter(
    val category: Category? = null,
    val month: YearMonth? = null,
)

interface SearchRepository {
    /** Newest first. Never finds a message in the recycle bin. */
    suspend fun search(
        typed: String,
        filter: SearchFilter,
        after: SearchPosition?,
        limit: Int,
    ): SearchPage
}

interface ImportController {
    /** Starts or goes on with the first import. A second call joins the one there is. */
    fun start()

    /** Goes on now, also while the battery is low. */
    fun resumeNow()

    fun stop()
}
