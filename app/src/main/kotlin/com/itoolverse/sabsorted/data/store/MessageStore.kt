// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.MessageHandle
import kotlinx.coroutines.flow.Flow

/** Absence proves nothing unless the answer is [Rows] (DATA-14). */
sealed interface StoreAnswer<out T> {
    class Rows<T>(
        val value: T,
    ) : StoreAnswer<T>

    /** The SMS role or the permission is missing, before or after the read. */
    data object NoAccess : StoreAnswer<Nothing>

    /** The query failed or gave no cursor. */
    data object Failed : StoreAnswer<Nothing>
}

/** The last message read of each kind in newest-first order, null before the first. Holds times and ids only. */
data class StorePosition(
    val sms: At? = null,
    val mms: At? = null,
) {
    data class At(
        val dateMs: Long,
        val id: Long,
    )
}

/** [next] is where the following page starts; [isLast] is true when nothing is left. */
class StorePage(
    val messages: List<StoredMessage>,
    val next: StorePosition,
    val isLast: Boolean,
)

class StubPage(
    val stubs: List<MessageStub>,
    val next: StorePosition,
    val isLast: Boolean,
)

data class HighestIds(
    val sms: Long,
    val mms: Long,
)

/** Values of a received SMS. */
class NewSms(
    val sender: String?,
    val body: String,
    val arrivedAtMs: Long,
    val sentAtMs: Long?,
    val subId: Int?,
) {
    override fun toString() = "NewSms(content hidden)"
}

/**
 * Android's shared store, the main copy of every message (DATA-1). Every call checks the SMS role and the
 * permission first. Nothing here deletes a message or changes its text.
 */
@Suppress("TooManyFunctions") // One for each thing asked of the store.
interface MessageStore {
    /** Both kinds together, newest first by `date`, then by id. Never more than [limit] messages. */
    suspend fun newestFirst(
        after: StorePosition,
        limit: Int,
    ): StoreAnswer<StorePage>

    /** As [newestFirst], the light columns only. */
    suspend fun newestStubs(
        after: StorePosition,
        limit: Int,
    ): StoreAnswer<StubPage>

    /**
     * The light columns of the messages of [kind] sent more than a day after the time the store dates them,
     * which lists show by when they were sent. By id, a page starting after [afterId], as [stubs].
     */
    suspend fun sentLater(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): StoreAnswer<List<MessageStub>>

    /** Every message of [kind] at exactly [dateMs], for counting equal ones. */
    suspend fun readAt(
        kind: MessageKind,
        dateMs: Long,
    ): StoreAnswer<List<StoredMessage>>

    /** Every message of [kind] in the second that starts at [secondMs], for telling compatible ones. */
    suspend fun readInSecond(
        kind: MessageKind,
        secondMs: Long,
    ): StoreAnswer<List<StoredMessage>>

    /** By id, starting after [afterId]: Long.MIN_VALUE for all of them. An empty list means the end. */
    suspend fun stubs(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): StoreAnswer<List<MessageStub>>

    /** The light columns of those of [refs] that exist, in no set order. */
    suspend fun stubsAt(refs: Collection<MessageRef>): StoreAnswer<List<MessageStub>>

    /** Those of [refs] that exist, in no set order. */
    suspend fun read(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>>

    /**
     * Who those of [refs] that exist are from or to, with their box, times and SIM, and no text, subject or
     * part, for much less than [read] costs. In no set order. One that could not be read is left out.
     */
    suspend fun readParties(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>>

    suspend fun highestIds(): StoreAnswer<HighestIds>

    suspend fun count(): StoreAnswer<Int>

    /** The addresses the person has written to, as stored, each once. */
    suspend fun writtenTo(): StoreAnswer<Set<String>>

    /**
     * Saves a received SMS, unread and unseen. Returns its id, or 0 when the store refused it (DATA-3).
     * It takes no lock and opens no database, so that nothing of ours can hold it up.
     */
    fun insertIncoming(sms: NewSms): Long

    /**
     * Marks those of [messages] that are still the ones shown, told by their exact prints: Android can give an id
     * to another message. One that changed is left as it is. How many rows changed.
     */
    suspend fun setRead(
        messages: Collection<MessageHandle>,
        read: Boolean,
        ownNumbers: OwnNumbers,
    ): StoreAnswer<Int>

    /** Emits after any app changed the store, while collected. */
    fun changes(): Flow<Unit>
}
