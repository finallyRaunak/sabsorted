// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import java.io.File

/** The phone state file could not be read. */
class PhoneStateUnavailable : Exception("phone state unavailable")

interface PhoneStateRepository {
    /** The state now and after each change. Throws [PhoneStateUnavailable] when it cannot be read. */
    val state: Flow<PhoneState>

    /** False when nothing could be saved. */
    suspend fun update(change: (PhoneState) -> PhoneState): Boolean
}

/** Typed searches are one string, so that their order is kept. No typed text holds this character. */
private const val SEARCH_SEPARATOR = "\u0000"
private const val SIM_SEPARATOR = "="
private const val PURGE_SUSPENDED = "purge_suspended"

private val PHONE_STATE_FIELDS: List<PreferenceField<PhoneState, *>> =
    listOf(
        stringSetField(
            "sim_countries",
            { simCountries },
            { copy(simCountries = it) },
            { stored -> stored.mapNotNull(::simCountry).toMap() },
            { countries, _ -> countries.map { (sim, country) -> "$sim$SIM_SEPARATOR$country" }.toSet() },
        ),
        stringSetField("own_numbers", { ownNumbers }, { copy(ownNumbers = it) }, { it }, { numbers, _ -> numbers }),
        stringField(
            "recent_searches",
            { recentSearches },
            { copy(recentSearches = it) },
            { stored -> stored.split(SEARCH_SEPARATOR).filter { it.isNotEmpty() } },
            { it.joinToString(SEARCH_SEPARATOR) },
        ),
        optionalEnumField("confirmed_bin_limit", { confirmedBinLimit }, { copy(confirmedBinLimit = it) }),
        booleanField(PURGE_SUSPENDED, { purgeSuspended }, { copy(purgeSuspended = it) }),
        booleanField("settings_were_reset", { settingsWereReset }, { copy(settingsWereReset = it) }),
        optionalLongField("user_data_set_aside_at", { userDataSetAsideAt }, { copy(userDataSetAsideAt = it) }),
        optionalLongField("last_seen_ms", { lastSeenMs }, { copy(lastSeenMs = it) }),
        booleanField("app_lock", { appLock }, { copy(appLock = it) }),
        enumField("usage_consent", { usageConsent }, { copy(usageConsent = it) }),
    )

private fun simCountry(stored: String): Pair<Int, String>? {
    val sim = stored.substringBefore(SIM_SEPARATOR).toIntOrNull()
    val country = stored.substringAfter(SIM_SEPARATOR, "")
    return if (sim == null || country.isEmpty()) null else sim to country
}

/**
 * [file] ends in `.preferences_pb`. A damaged one is kept in [damagedFolder]. What follows it has no confirmed
 * bin limit and no consent, and automatic removal waits (DATA-40).
 */
class PhoneStateStore(
    file: File,
    damagedFolder: File,
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
) : PhoneStateRepository {
    private val preferences =
        PreferencesFile(
            file,
            scope,
            PhoneState(),
            PHONE_STATE_FIELDS,
            ::PhoneStateUnavailable,
            DamagedFolder(damagedFolder),
        ) { preferencesOf(booleanPreferencesKey(PURGE_SUSPENDED) to true) }

    override val state: Flow<PhoneState> = preferences.values

    override suspend fun update(change: (PhoneState) -> PhoneState) = preferences.update(change)
}
