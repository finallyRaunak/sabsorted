// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.Origin
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

private const val MINUTE = 60_000L
private const val FAR = 10_000

/** A store, the writers of both databases, and lists over them whose databases a test can take away. */
class ListWorld(
    val sync: SyncWorld = SyncWorld(),
) {
    var derivedThere = true
    var userThere = true

    /** Runs before the index is read, to fail there. */
    var onIndex: () -> Unit = {}

    val databases =
        object : ListDatabases {
            override suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T? {
                onIndex()
                return if (derivedThere) work(sync.derived) else null
            }

            override suspend fun <T> user(work: suspend (UserDatabase) -> T): T? =
                if (userThere) work(sync.user) else null
        }

    fun repository(
        reading: ListReading = ListReading(),
        observed: List<Flow<Any?>> = emptyList(),
        store: MessageStore = sync.store,
    ) = StoredMessageRepository(
        databases = databases,
        store = store,
        sims = sync.phone,
        formatter = sync.phone,
        countries = Countries(sync.phoneState, sync.phone),
        ownNumbers = { OwnNumbers() },
        observed = observed,
        importProgress = flowOf(ImportProgress.NotStarted),
        reading = reading,
    )

    /** Message [id] from [sender]; a higher id is a minute newer. */
    @Suppress("LongParameterList") // Every value has a default.
    fun message(
        id: Long,
        sender: Int = 1,
        dateMs: Long = MADE_UP_TIME + id * MINUTE,
        body: String = "Made-up note $id.",
        box: MessageBox = MessageBox.INBOX,
        dateSentMs: Long? = null,
    ): StoredMessage =
        storedSms(
            id = id,
            address = phoneSender(sender),
            body = body,
            dateMs = dateMs,
            box = box,
            dateSentMs = dateSentMs,
            // As Android does: one thread for each sender.
            threadId = sender.toLong(),
        ).also { sync.store.add(it) }

    fun key(sender: Int) = checkNotNull(KeyMaker(sync.phone, OwnNumbers()).senderKey(phoneSender(sender), "IN")).value

    suspend fun index(vararg messages: StoredMessage) {
        sync.writer.write(messages.toList(), Origin.IMPORT)
    }

    suspend fun bin(message: StoredMessage) = decide { sync.decisions.moveToBin(listOf(sync.handle(message))) }

    suspend fun archive(sender: Int) = decide { sync.decisions.setArchived(key(sender), true) }

    suspend fun spam(sender: Int) = decide { sync.decisions.markSpam(key(sender)) }

    suspend fun star(message: StoredMessage) = decide { sync.decisions.setStarred(sync.handle(message), true) }

    suspend fun block(sender: Int) = decide { sync.decisions.setOnList(key(sender), SenderList.BLOCKED, true) }

    private suspend fun decide(act: suspend () -> Decided) {
        check(act().outcome == DecisionOutcome.DONE)
        sync.catchUp.run()
    }

    /** The newest message of each chat of the list, by id, read to its end. */
    suspend fun chats(
        place: MessagePlace = MessagePlace.INBOX,
        category: Category? = null,
        limit: Int = FAR,
    ): List<Long> = repository().chats(place, category).all(limit).map { it.newest.handle.ref.id }

    suspend fun chat(
        sender: Int,
        limit: Int = FAR,
    ): List<Long> = repository().chat(key(sender)).all(limit).map { it.handle.ref.id }

    suspend fun starred(limit: Int = FAR): List<Long> = repository().starred().all(limit).map { it.handle.ref.id }

    /** Puts another message under [id], of the same date unless told otherwise. */
    fun reuse(
        id: Long,
        sender: Int,
        dateMs: Long = MADE_UP_TIME + id * MINUTE,
        box: MessageBox = MessageBox.INBOX,
    ) = sync.store.replace(
        ref(id),
        storedSms(
            id = id,
            address = phoneSender(sender),
            body = "Another made-up note.",
            dateMs = dateMs,
            box = box,
            threadId = sender.toLong(),
        ),
    )

    fun ref(id: Long) = MessageRef(MessageKind.SMS, id)
}

/** Every page of at most [limit], to the end. */
suspend fun <T> Pager<T>.all(limit: Int): List<T> {
    val found = mutableListOf<T>()
    do {
        val page = next(limit)
        check(page.size <= limit)
        found += page
    } while (page.isNotEmpty())
    return found
}
