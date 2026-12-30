// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A store and both databases with a message in every list, and the check over them.

package com.itoolverse.sabsorted.lab.data

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.ImportProgress
import com.itoolverse.sabsorted.data.repository.ListSources
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.repository.StoreHeads
import com.itoolverse.sabsorted.data.repository.StoredMessageRepository
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePosition
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.flowOf

internal fun sms(id: Long) = MessageRef(MessageKind.SMS, id)

internal val MMS_1 = MessageRef(MessageKind.MMS, 1)

internal class CheckWorld(
    val sync: SyncWorld,
) {
    /** The store as the check lists it for itself. Null stands for a read that failed. */
    val raw =
        RawStore {
            val answer = sync.store.newestStubs(StorePosition(), Int.MAX_VALUE) as? StoreAnswer.Rows
            answer?.value?.stubs?.map { RawMessage(it.ref, it.dateMs, it.box, it.isRead, it.threadId) }
        }

    private val countries get() = Countries(sync.phoneState, sync.phone)

    fun lists(): ListReader {
        val own: suspend () -> OwnNumbers = { OwnNumbers() }
        val repository =
            StoredMessageRepository(
                databases = sync.databases,
                store = sync.store,
                sims = sync.phone,
                formatter = sync.phone,
                countries = countries,
                ownNumbers = own,
                observed = emptyList(),
                importProgress = flowOf(ImportProgress.NotStarted),
                nowMs = sync.phone::nowMs,
            )
        val heads = StoreHeads(sync.store)
        return AppLists(
            repository,
            ListSources(sync.databases, sync.store, heads, sync.phone, sync.phone, countries, own, sync.phone::nowMs),
        )
    }

    suspend fun check(
        lists: ListReader = lists(),
        raw: RawStore = this.raw,
    ) = DataCheck(sync.databases, sync.store, raw, lists, sync.phone, { OwnNumbers() }, RULE_VERSION).run()

    /** Messages 1 to 8 and a picture message, imported, then a decision for each list. */
    suspend fun fill() {
        (1L..8L).forEach {
            val body = "Made-up note $it."
            sync.store.add(storedSms(it, phoneSender(it.toInt()), body, MADE_UP_TIME + it * 1_000))
        }
        sync.store.add(storedSms(9, phoneSender(9), "Made-up draft.", MADE_UP_TIME, MessageBox.DRAFT))
        sync.store.add(storedMms(1, dateMs = MADE_UP_TIME + 20_000))
        sync.import.run()
        sync.decisions.moveToBin(listOf(handle(sms(1))))
        sync.decisions.setStarred(handle(sms(2)), true)
        sync.decisions.markSpam(sync.rowOf(sms(3)).chatKey)
        sync.decisions.setOnList(checkNotNull(sync.rowOf(sms(4)).senderKey), SenderList.BLOCKED, true)
        sync.decisions.setArchived(sync.rowOf(sms(5)).chatKey, true)
        sync.decisions.moveTo(handle(sms(6)), Category.OFFERS, alsoFuture = true)
        sync.decisions.setPinned(sync.rowOf(sms(7)).chatKey, true)
        sync.catchUp.run()
    }

    suspend fun handle(ref: MessageRef) = MessageHandle(ref, sync.rowOf(ref).exactPrint)

    /** Changes derived.db behind the back of the app. */
    suspend fun sql(statement: String) =
        sync.derived.useWriterConnection { connection -> connection.usePrepared(statement) { it.step() } }

    suspend fun change(
        ref: MessageRef,
        assignment: String,
    ) = sql("UPDATE message SET $assignment WHERE kind = '${ref.kind.name}' AND provider_id = ${ref.id}")
}
