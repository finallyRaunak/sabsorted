package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer

/** What [LateCodes] reads with: those of [refs] that are there, and none when the store gives no answer. */
suspend fun MessageStore.readOrNone(refs: List<MessageRef>): List<StoredMessage> =
    (read(refs) as? StoreAnswer.Rows)?.value.orEmpty()
