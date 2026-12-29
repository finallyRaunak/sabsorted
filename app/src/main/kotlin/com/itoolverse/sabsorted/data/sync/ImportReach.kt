// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.store.StorePosition

/**
 * Which messages without a row the first import will not come to. All of them once it has finished, none
 * before it has started. While it runs: those above the ids it noted at its start, and those in the part of
 * the newest-first order it has passed.
 */
internal class ImportReach private constructor(
    private val isFinished: Boolean,
    private val isStarted: Boolean,
    private val highest: Map<MessageKind, Long>,
    private val position: StorePosition,
) {
    fun leftBehind(stub: MessageStub): Boolean {
        val id = stub.ref.id
        val kind = stub.ref.kind
        val at = if (kind == MessageKind.SMS) position.sms else position.mms
        val isPassed = at != null && (stub.dateMs > at.dateMs || (stub.dateMs == at.dateMs && id >= at.id))
        return isFinished || (isStarted && (isPassed || id > (highest[kind] ?: Long.MAX_VALUE)))
    }

    companion object {
        suspend fun read(derived: DerivedDatabase): ImportReach {
            val dao = derived.dao()
            val highest =
                listOf(MessageKind.SMS to SyncKey.HIGHEST_SMS_ID, MessageKind.MMS to SyncKey.HIGHEST_MMS_ID)
                    .mapNotNull { (kind, key) -> dao.state(key)?.toLongOrNull()?.let { kind to it } }
                    .toMap()
            return ImportReach(
                dao.state(SyncKey.IMPORT_FINISHED) != null,
                dao.state(SyncKey.IMPORT_TOTAL) != null,
                highest,
                positionFrom(dao.state(SyncKey.IMPORT_POSITION)),
            )
        }
    }
}
