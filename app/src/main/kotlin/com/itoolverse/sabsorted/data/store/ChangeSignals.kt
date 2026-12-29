// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Changes that are announced by a callback, as a flow.

@file:Suppress("MatchingDeclarationName") // Named after what it does, not after what the function takes.

package com.itoolverse.sabsorted.data.store

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** One listener for one collection. [unregister] is called also after a [register] that failed half way. */
internal class Registration(
    val register: () -> Unit,
    val unregister: () -> Unit,
)

/**
 * Emits each time what [listener] was given is called, while collected. Without the permission to register it
 * ends at once: then nothing is kept between two lists, which read the store when opened.
 */
@Suppress("SwallowedException") // Without the permission it stays quiet.
internal fun changeSignals(listener: (onChange: () -> Unit) -> Registration): Flow<Unit> =
    callbackFlow {
        val registration = listener { trySend(Unit) }
        try {
            registration.register()
        } catch (e: SecurityException) {
            // The flow ends, so that nobody counts on it.
            close()
        }
        awaitClose { registration.unregister() }
    }.conflate()
