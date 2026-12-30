// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A table of steps.
@file:Suppress("LongMethod", "CyclomaticComplexMethod", "ReturnCount", "MaxLineLength")

// The steps of the phone and of the app.

package com.itoolverse.sabsorted.data.sequence

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

internal suspend fun SequenceApp.stepOfTheApp(op: Op) {
    when (op.kind) {
        OpKind.RENAME -> {
            val sender = 1 + op.a % 4
            names[sender]?.let { oldNames += it }
            if (op.b % 4 == 0) names.remove(sender) else names[sender] = "kx${++nameNumber}vz"
            changeContacts()
        }

        OpKind.CONTACTS_AWAY -> {
            phone.contactsAllowed = false
            isIndexClean = false
            indexedNames = emptyMap()
        }

        OpKind.CONTACTS_BACK -> {
            phone.contactsAllowed = true
            isWithdrawnDone = false
            changeContacts()
        }

        OpKind.CONTACTS_FAIL -> {
            phone.contacts = null
            isIndexClean = false
            indexedNames = emptyMap()
        }

        OpKind.OWN_NUMBER_KNOWN -> {
            reported = mapOf(1 to phoneSender(OWN_NUMBER))
        }

        OpKind.ALERTED -> {
            val one = live.values.filter { hasCode(it.full) && it.full.box.isIncoming }.pick(op.a) ?: return
            if (sync.onMessageStored(one.ref) != PassEnd.CLEAN) return
            access.derived { derived ->
                derived.useWriterConnection { connection ->
                    connection.usePrepared(
                        "UPDATE message SET code_alerted = 1 WHERE kind = '${one.ref.kind}' " +
                            "AND provider_id = ${one.ref.id}",
                    ) { it.step() }
                }
            }
            one.uid.alerted = true
        }

        OpKind.PASS -> {
            finishedClean(sync.onStoreChanged())
        }

        OpKind.OPENED -> {
            val end = sync.onAppOpened()
            finishedClean(end)
            if (end == PassEnd.CLEAN && isUserThere && isImported) contactsDone()
        }

        OpKind.STORED -> {
            val one = if (op.b % 4 == 0) newMms(op) else newSms(op)
            sync.onMessageStored(one.ref)
        }

        OpKind.START -> {
            restart()
            start()
            live.values.forEach { if (isIndexClean) it.isOldMoved = false }
        }

        OpKind.DEATH -> {
            death(op)
        }

        OpKind.DERIVED_LOST -> {
            close()
            root
                .resolve("databases")
                .listFiles()
                .orEmpty()
                .filter { it.name.startsWith("derived") }
                .forEach { it.delete() }
            isImported = false
            isIndexClean = false
            live.values.forEach { it.isUnindexed = false }
            open()
            undos.clear()
            isUserThere = true
            if (op.b % 3 != 0) start()
        }

        OpKind.USER_AWAY -> {
            isUserThere = false
        }

        OpKind.USER_BACK -> {
            isUserThere = true
        }

        OpKind.STORE_FAILS -> {
            store.failNext = 1 + op.a % 3
            if (op.b % 2 == 0) sync.onStoreChanged() else sync.onAppOpened()
            store.failNext = 0
            isIndexClean = false
        }

        else -> {
            Unit
        }
    }
}
