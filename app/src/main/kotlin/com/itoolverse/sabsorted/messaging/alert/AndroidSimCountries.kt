package com.itoolverse.sabsorted.messaging.alert

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionManager
import com.itoolverse.sabsorted.data.store.countryCodeOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AndroidSimCountries(
    private val context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ToldCountries {
    override suspend fun ofSims(): Map<Int, String>? =
        withContext(dispatcher) {
            runCatching {
                val allowed =
                    context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
                        PackageManager.PERMISSION_GRANTED
                if (!allowed) return@runCatching null
                context
                    .getSystemService(SubscriptionManager::class.java)
                    ?.activeSubscriptionInfoList
                    ?.mapNotNull { sim -> countryCodeOf(sim.countryIso)?.let { sim.subscriptionId to it } }
                    ?.toMap()
            }.getOrNull()
        }
}
