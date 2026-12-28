// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.net.toUri
import com.itoolverse.sabsorted.lab.LabRole
import com.itoolverse.sabsorted.lab.insertRow
import com.itoolverse.sabsorted.lab.isLabEmulator

/** The same message and no other: checked in the write itself. */
private const val SAME_MESSAGE = "address=? AND date=? AND body=?"

private fun sameMessage(record: SendRecord) = arrayOf(record.number, record.dateMillis.toString(), record.text)

/**
 * Android as the send steps see it. Everything that sends or writes refuses off an emulator.
 * A write that throws counts as refused; its message is dropped, since it could quote content.
 */
@Suppress("TooManyFunctions")
internal class AndroidSendPlatform(
    context: Context,
) : SendPlatform {
    private val context = context.applicationContext

    override fun isAllowed() = isLabEmulator()

    override fun isRoleHeld() = LabRole(context).isHeld()

    // Without the permission the call throws, which reads as no SIM.
    @SuppressLint("MissingPermission")
    override fun activeSims(): List<Int> =
        runCatching {
            context
                .getSystemService(SubscriptionManager::class.java)
                ?.activeSubscriptionInfoList
                ?.map { it.subscriptionId }
        }.getOrNull().orEmpty()

    override fun defaultSim() = SmsManager.getDefaultSmsSubscriptionId()

    override fun elapsedMillis() = SystemClock.elapsedRealtime()

    override fun wallMillis() = System.currentTimeMillis()

    override fun bootCount() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    override fun insertFailedRow(record: SendRecord): Long {
        if (!isAllowed() || !isRoleHeld()) return 0
        val row =
            ContentValues().apply {
                put(Telephony.Sms.ADDRESS, record.number)
                put(Telephony.Sms.BODY, record.text)
                put(Telephony.Sms.DATE, record.dateMillis)
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
                put(Telephony.Sms.TYPE, BOX_FAILED)
                if (record.subId >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, record.subId)
            }
        return insertRow { context.contentResolver.insert(Telephony.Sms.CONTENT_URI, row) }
    }

    override fun findRow(
        record: SendRecord,
        claimed: Set<Long>,
    ): Long =
        runCatching {
            context.contentResolver
                .query(
                    Telephony.Sms.CONTENT_URI,
                    arrayOf(Telephony.Sms._ID),
                    SAME_MESSAGE,
                    sameMessage(record),
                    null,
                )?.use { cursor ->
                    generateSequence { if (cursor.moveToNext()) cursor.getLong(0) else null }
                        .firstOrNull { it !in claimed }
                }
        }.getOrNull() ?: 0

    /** The box the send's row is in, or 0 when there is no such row. */
    fun box(record: SendRecord): Int =
        runCatching {
            context.contentResolver
                .query(row(record), arrayOf(Telephony.Sms.TYPE), null, null, null)
                ?.use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrNull() ?: 0

    override fun setBox(
        record: SendRecord,
        box: Int,
    ): Int {
        if (!isAllowed()) return 0
        val values = ContentValues().apply { put(Telephony.Sms.TYPE, box) }
        return runCatching {
            context.contentResolver.update(row(record), values, SAME_MESSAGE, sameMessage(record))
        }.getOrDefault(0)
    }

    override fun deleteRow(record: SendRecord): Int {
        if (!isAllowed()) return 0
        // Not the row's own address: deleting by it ignores the selection.
        return runCatching {
            context.contentResolver.delete(
                Telephony.Sms.CONTENT_URI,
                "_id=? AND $SAME_MESSAGE",
                (listOf(record.rowId.toString()) + sameMessage(record)).toTypedArray(),
            )
        }.getOrDefault(0)
    }

    override fun divide(
        text: String,
        subId: Int,
    ): List<String> = manager(subId).divideMessage(text)

    override fun send(
        record: SendRecord,
        parts: List<String>,
    ) {
        check(isAllowed() && MADE_UP_NUMBER.matches(record.number))
        val sent = parts.indices.map { request(record, it + 1, ResultKind.SENT) }
        val delivery = parts.indices.map { request(record, it + 1, ResultKind.DELIVERY) }
        manager(record.subId).sendMultipartTextMessage(
            record.number,
            null,
            ArrayList(parts),
            ArrayList(sent),
            if (record.wantDelivery) ArrayList(delivery) else null,
        )
    }

    private fun row(record: SendRecord): Uri = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, record.rowId)

    private fun manager(subId: Int): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(SmsManager::class.java)
            if (subId < 0) manager else manager.createForSubscriptionId(subId)
        } else {
            @Suppress("DEPRECATION")
            if (subId < 0) SmsManager.getDefault() else SmsManager.getSmsManagerForSubscriptionId(subId)
        }

    // Mutable, so that Android can add the error code or the report. The intent names our receiver.
    private fun request(
        record: SendRecord,
        part: Int,
        kind: ResultKind,
    ): PendingIntent {
        val address = ResultAddress(record.id, record.attempt, part, kind)
        val intent =
            Intent(context, LabSendResultReceiver::class.java).setData(address.toString().toUri())
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, 0, intent, mutable)
    }
}
