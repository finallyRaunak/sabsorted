// The made-up store of sending, failing as the app's own does: it answers that it could not.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.messaging.fake.FakeSendStore

/** Each call that [point] fails is one the store refuses. */
internal fun FakeSendStore.refusesInstead(point: () -> Unit) {
    beforeCall = { call ->
        refused.clear()
        runCatching(point).onFailure { refused += call }
    }
}

/**
 * Whether the call that is about to fail is one of [methods] in [file]: a made-up part that throws where the app's
 * own never does, as that catches all that Android or a disk throws (see AdapterPrivacyTest).
 */
internal fun isStandInFor(
    file: String,
    methods: Set<String>,
): Boolean = Throwable().stackTrace.any { it.fileName == file && it.methodName in methods }
