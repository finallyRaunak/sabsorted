// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.PhoneStateUnavailable
import com.itoolverse.sabsorted.data.store.SimCards
import kotlinx.coroutines.flow.first

/** The country set for each SIM, which the person can change, else what the SIM says (DATA-41). */
class Countries(
    private val settings: PhoneStateRepository,
    private val sims: SimCards,
) {
    /** Of a message on [subId] that has no country recorded. Null when it cannot be known. */
    suspend fun ofSim(subId: Int?): String? = subId?.let { set()[it] } ?: sims.countryOf(subId)

    private suspend fun set(): Map<Int, String> =
        try {
            settings.state.first().simCountries
        } catch (ignored: PhoneStateUnavailable) {
            emptyMap()
        }
}
