// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.di

import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.sync.toOwnNumbers
import kotlinx.coroutines.flow.first

/** This phone's own numbers as they are known now, with those it had before. */
class KnownNumbers(
    private val phoneState: PhoneStateRepository,
) {
    suspend fun now() = phoneState.state.first().toOwnNumbers()
}
