package com.itoolverse.sabsorted.messaging.send

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.telephony.SmsManager
import android.telephony.SubscriptionManager

/** The calls of [SmsPort] one by one, so that what is done with them is tested without Android. */
internal interface Radio<R> {
    fun sims(): List<Sim>?

    fun defaultSmsSubId(): Int

    fun divide(
        text: String,
        subId: Int,
    ): List<String>

    /** The request whose result comes back under [address]. */
    fun request(
        address: ResultAddress,
        flags: Int,
    ): R

    fun sendMultipart(
        address: String,
        parts: List<String>,
        subId: Int,
        sent: List<R>,
        delivered: List<R>?,
    )

    fun bootCount(): Int

    fun elapsedMs(): Long

    fun uptimeMs(): Long
}

internal class RadioSmsPort<R>(
    private val radio: Radio<R>,
    private val sdk: Int,
) : SmsPort {
    override fun sims() = radio.sims()

    override fun defaultSmsSim() = radio.defaultSmsSubId().takeIf { it >= 0 }

    override fun parts(
        text: String,
        subId: Int,
    ) = radio.divide(text, subId)

    override fun send(
        address: String,
        parts: List<String>,
        subId: Int,
        sent: List<ResultAddress>,
        delivered: List<ResultAddress>?,
    ) {
        check(radio.sims().orEmpty().any { it.subId == subId }) { "sim" }
        check(parts.isNotEmpty() && sent.size == parts.size) { "requests" }
        check(delivered == null || delivered.size == parts.size) { "requests" }
        val flags = requestFlags()
        radio.sendMultipart(
            address,
            parts,
            subId,
            sent.map { radio.request(it, flags) },
            delivered?.map { radio.request(it, flags) },
        )
    }

    override fun bootCount() = radio.bootCount()

    override fun elapsedMs() = radio.elapsedMs()

    override fun uptimeMs() = radio.uptimeMs()

    /*
     * Mutable, so that Android can add the error code and the report; before API 31 every request is. Nothing
     * else: where an address is used again the request there already is serves, and both hand-overs are heard.
     * Cancelling it would lose the late result of the first, and a one-time request would lose every report
     * after "still trying".
     */
    @SuppressLint("InlinedApi") // The level is checked against the one passed in.
    private fun requestFlags() = if (sdk >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
}

private class AndroidRadio(
    private val context: Context,
) : Radio<PendingIntent> {
    /*
     * Null without the permission or telephony, and where the call gives none. Android answers an empty list of
     * its own when its service fails, which cannot be told from no SIM.
     */
    @SuppressLint("MissingPermission")
    override fun sims(): List<Sim>? {
        val permission = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
        if (permission != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            context
                .getSystemService(SubscriptionManager::class.java)
                ?.activeSubscriptionInfoList
                ?.map { Sim(it.subscriptionId, it.simSlotIndex, it.displayName?.toString()) }
        }.getOrNull()
    }

    override fun defaultSmsSubId() = SubscriptionManager.getDefaultSmsSubscriptionId()

    override fun divide(
        text: String,
        subId: Int,
    ): List<String> = manager(subId).divideMessage(text)

    override fun request(
        address: ResultAddress,
        flags: Int,
    ): PendingIntent {
        val intent = Intent(context, SendResultReceiver::class.java).setData(address.toUri())
        return PendingIntent.getBroadcast(context, 0, intent, flags)
    }

    // Also for one part. The caller holds the permission; without it this throws.
    @SuppressLint("MissingPermission")
    override fun sendMultipart(
        address: String,
        parts: List<String>,
        subId: Int,
        sent: List<PendingIntent>,
        delivered: List<PendingIntent>?,
    ) = manager(subId).sendMultipartTextMessage(
        address,
        null,
        ArrayList(parts),
        ArrayList(sent),
        delivered?.let { ArrayList(it) },
    )

    override fun bootCount() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    override fun elapsedMs() = SystemClock.elapsedRealtime()

    override fun uptimeMs() = SystemClock.uptimeMillis()

    private fun manager(subId: Int): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java).createForSubscriptionId(subId)
        } else {
            @Suppress("DEPRECATION") // Its replacement came with API 31.
            SmsManager.getSmsManagerForSubscriptionId(subId)
        }
}

/** [SmsPort] over Android's SmsManager. */
class AndroidSmsPort(
    context: Context,
) : SmsPort by RadioSmsPort(AndroidRadio(context.applicationContext), Build.VERSION.SDK_INT)
