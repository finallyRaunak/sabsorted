// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The app's own instances, so that a command acts on the same objects as the app, never on second ones.

package com.itoolverse.sabsorted.lab.data

import android.content.Context
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.repository.DecisionRepository
import com.itoolverse.sabsorted.data.repository.ListSources
import com.itoolverse.sabsorted.data.repository.MessageRepository
import com.itoolverse.sabsorted.data.repository.SearchRepository
import com.itoolverse.sabsorted.data.repository.StoreHeads
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.DataStartup
import com.itoolverse.sabsorted.data.sync.FirstImport
import com.itoolverse.sabsorted.data.sync.MessageSync
import com.itoolverse.sabsorted.data.sync.Rebuild
import com.itoolverse.sabsorted.di.KnownNumbers
import com.itoolverse.sabsorted.parser.RULE_VERSION
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
@Suppress("TooManyFunctions", "ComplexInterface") // One for each instance a command needs.
internal interface DataEntryPoint {
    fun databases(): DatabaseAccess

    fun store(): MessageStore

    fun lock(): WriterLock

    fun catchUp(): CatchUp

    fun decisions(): DecisionRepository

    fun messages(): MessageRepository

    fun search(): SearchRepository

    fun firstImport(): FirstImport

    fun rebuild(): Rebuild

    fun startup(): DataStartup

    fun sync(): MessageSync

    fun phoneState(): PhoneStateRepository

    fun phone(): AndroidPhoneFacts

    fun countries(): Countries

    fun numbers(): KnownNumbers
}

internal fun dataOf(context: Context): DataEntryPoint =
    EntryPointAccessors.fromApplication(context.applicationContext, DataEntryPoint::class.java)

internal fun DataEntryPoint.check(context: Context): DataCheck {
    val sources =
        ListSources(
            databases(),
            store(),
            StoreHeads(store()),
            phone(),
            phone(),
            countries(),
            numbers()::now,
            phone()::nowMs,
        )
    return DataCheck(
        databases = databases(),
        store = store(),
        raw = AndroidRawStore(context.contentResolver),
        lists = AppLists(messages(), sources),
        sims = phone(),
        ownNumbers = numbers()::now,
        ruleVersion = RULE_VERSION,
    )
}
