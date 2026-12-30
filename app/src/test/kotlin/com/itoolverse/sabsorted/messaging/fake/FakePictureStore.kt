package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.store.AndroidPictureStore
import com.itoolverse.sabsorted.data.store.AndroidReceiveStore
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.SmsAccess

/** The app's own [PictureStore] over the made-up tables of [android]. */
fun fakePictureStore(
    android: FakeReceiveTables,
    phone: MadePhone = MadePhone(),
): PictureStore {
    val access =
        object : SmsAccess {
            override fun isReady() = phone.ready
        }
    return AndroidPictureStore(
        access,
        android.pictureTables,
        AndroidReceiveStore(access, android.tables),
        { phone.nowSeconds * 1_000 },
        "com.itoolverse.sabsorted",
    )
}
