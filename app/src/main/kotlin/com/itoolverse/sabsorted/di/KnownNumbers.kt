// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.di

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import kotlinx.coroutines.flow.first

/** This phone's own numbers as they are known now. */
class KnownNumbers(
    private val phoneState: PhoneStateRepository,
) {
    suspend fun now() =
        OwnNumbers(
            phoneState.state
                .first()
                .ownNumbers.values,
        )
}
