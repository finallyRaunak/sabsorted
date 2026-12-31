// Whether Android's store says rightly who saved a message (DATA-18).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.ReceiveStore

/** Reads back `creator` of one of our own inserts, until each of the two stores has answered once. */
class CreatorCheck(
    private val store: () -> ReceiveStore,
    private val phoneState: PhoneStateRepository,
    private val ownPackage: String,
) {
    suspend fun check(ref: MessageRef) {
        val phone = phoneState.readOrNull()
        val isSms = ref.kind == MessageKind.SMS
        val known = if (isSms) phone?.isSmsCreatorTrusted else phone?.isMmsCreatorTrusted
        if (phone == null || known != null) return
        // Without an answer nothing is decided, and until then `creator` silences nothing.
        val creator = store().creatorOf(ref) ?: return
        val isOurs = creator == ownPackage
        phoneState.update {
            if (isSms) it.copy(isSmsCreatorTrusted = isOurs) else it.copy(isMmsCreatorTrusted = isOurs)
        }
    }
}
