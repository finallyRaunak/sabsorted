package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.PhoneStateUnavailable
import kotlinx.coroutines.flow.first

/** Null when it cannot be read. */
internal suspend fun PhoneStateRepository.readOrNull(): PhoneState? =
    try {
        state.first()
    } catch (ignored: PhoneStateUnavailable) {
        null
    }
