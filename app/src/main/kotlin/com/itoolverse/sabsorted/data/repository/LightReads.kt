// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import java.util.concurrent.ConcurrentHashMap

/** Who one message is from or to, and what else its keys and list date take. No text. */
internal class Light(
    val parties: List<Party>,
    val subId: Int?,
    val dateSentMs: Long?,
)

internal class Lights {
    val byRef = ConcurrentHashMap<MessageRef, Light>()

    // Most messages are of few parties, which are then held once.
    private val parties = ConcurrentHashMap<List<Pair<Int, String>>, List<Party>>()

    fun keep(message: StoredMessage) {
        val same = parties.getOrPut(message.parties.map { it.role.ordinal to it.address }) { message.parties }
        byRef[message.ref] = Light(same, message.subId, message.dateSentMs)
    }
}

/**
 * The light reads of the store, shared by the lists and kept as the heads are: only while the changes of the
 * store are watched, and until the next one.
 */
internal class LightReads(
    private val store: MessageStore,
) {
    val kept = Kept<Lights>()

    /**
     * The messages of [stubs] with their parties and no text. One that the store did not tell of is not in the
     * answer: so is every one of them when the read fails, and a picture message with no address.
     */
    suspend fun of(stubs: List<MessageStub>): Map<MessageRef, StoredMessage> {
        val lights = checkNotNull(kept.get(Unit) { Lights() })
        val missing = stubs.map { it.ref }.filterNot(lights.byRef::containsKey)
        if (missing.isNotEmpty()) {
            val answer = store.readParties(missing) as? StoreAnswer.Rows
            answer?.value.orEmpty().forEach {
                if (it.ref.kind == MessageKind.SMS || it.parties.isNotEmpty()) lights.keep(it)
            }
        }
        return stubs.mapNotNull { stub -> lights.byRef[stub.ref]?.let { stub.ref to message(stub, it) } }.toMap()
    }

    private fun message(
        stub: MessageStub,
        light: Light,
    ) = StoredMessage(
        ref = stub.ref,
        box = stub.box,
        parties = light.parties,
        body = "",
        dateMs = stub.dateMs,
        dateSentMs = light.dateSentMs,
        isRead = stub.isRead,
        subId = light.subId,
        threadId = stub.threadId,
    )
}
