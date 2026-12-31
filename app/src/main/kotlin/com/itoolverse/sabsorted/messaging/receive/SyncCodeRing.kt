package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.data.sync.CodeRing

/** The data layer's [CodeRing] with the floor and the knowledge of who saved a message that alerts go by. */
fun syncCodeRing(
    floor: () -> AlertFloor,
    store: () -> ReceiveStore,
    phoneState: PhoneStateRepository,
    ownPackage: String,
    clock: () -> Long = System::currentTimeMillis,
) = CodeRing(
    floorMs = { floor().now() },
    isOthers = { ref ->
        val window = AlertWindow(phoneState.readOrNull(), null, ownPackage, clock(), 0, 0)
        window.isOthers(ref.kind, store().creatorOf(ref))
    },
    clock = clock,
)
