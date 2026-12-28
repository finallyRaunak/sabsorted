// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Every command has the same signature, whether it needs all of it or not.
@file:Suppress("TooManyFunctions", "UnusedParameter")

package com.itoolverse.sabsorted.lab.send

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.itoolverse.sabsorted.lab.KillKind
import com.itoolverse.sabsorted.lab.KillPoint
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabCommand
import com.itoolverse.sabsorted.lab.LabFlags
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.labFlags

private const val DEFAULT_LIMIT_SECONDS = 600
private const val MILLIS = 1_000L

// The ids of the records of send-sim, and of the draft in send-state.
private const val SIM_COUNTRY = 1L
private const val SIM_OWN_NUMBER = 2L
private const val NETWORK_SIM_COUNTRY = 3L
private const val SIM_COUNT = 4L
private const val DRAFT = 0L

/** A value that could not be read: not allowed, or Android threw. */
private const val NOT_READABLE = -1L

/** FOUND in send-state is the state's ordinal plus this times the reason's ordinal. */
private const val REASON_UNIT = 100L
private const val HEX = 16

private class SendCommand(
    override val name: String,
    private val action: (Context, Bundle, LabLog) -> Unit,
) : LabCommand {
    override fun run(
        context: Context,
        args: Bundle,
        log: LabLog,
    ) = action(context, args, log)
}

private fun Bundle.number() = getString("number").orEmpty()

private fun Bundle.text(context: Context): String {
    val platform = AndroidSendPlatform(context)
    return labText(getBoolean("hindi"), getInt("parts", 1)) { platform.divide(it, -1).size }
}

/** Forgets the sends, drafts and settings of earlier runs. Rows in Android's store stay. */
private fun reset(
    context: Context,
    args: Bundle,
    log: LabLog,
) = LabSend.store(context).clear()

private fun configure(
    context: Context,
    args: Bundle,
    log: LabLog,
) = LabSend.store(context).edit { undoSeconds = args.getInt("undo") }

private fun draft(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    val text = args.text(context)
    LabSend.store(context).edit { drafts[args.number()] = text }
    val parts = AndroidSendPlatform(context).divide(text, -1).size
    log.add(LabArea.SEND, LabStep.WRITTEN, DRAFT, parts.toLong())
}

@Suppress("LongParameterList")
internal fun sendOnce(
    sender: SmsSender,
    flags: LabFlags,
    number: String,
    text: String,
    subId: Int = -1,
    checkSim: Boolean = true,
    kill: Boolean = false,
) {
    if (kill) flags.arm(KillPoint.AFTER_HANDOVER, KillKind.PROCESS)
    try {
        sender.prepare(number, text, subId)?.let { sender.handOver(it, checkSim) }
    } finally {
        // A kill that was not reached must not stay for a later send.
        if (kill) flags.arm(KillPoint.NONE, KillKind.PROCESS)
    }
}

/** Sends at once, with no undo time. With `kill`, the process dies right after the hand-over. */
private fun send(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    val text = args.text(context)
    LabSend.store(context).edit { wantDelivery = args.getBoolean("delivery") }
    sendOnce(
        sender = LabSend.sender(context),
        flags = labFlags(context),
        number = args.number(),
        text = text,
        subId = args.getInt("sub", -1),
        checkSim = !args.getBoolean("skipcheck"),
        kill = args.getBoolean("kill"),
    )
}

/**
 * Runs recovery, then logs for each send FOUND (state ordinal + 100 * reason ordinal) and OPENED
 * (the box of its row, 0 when there is none), and last VERIFIED (the length of the draft).
 */
private fun state(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    LabSend.sender(context).recover(args.getInt("limit", DEFAULT_LIMIT_SECONDS) * MILLIS)
    val platform = AndroidSendPlatform(context)
    val data = LabSend.store(context).read()
    data.sends.forEach {
        log.add(LabArea.SEND, LabStep.FOUND, it.id, it.state.ordinal + REASON_UNIT * it.reason.ordinal)
        log.add(LabArea.SEND, LabStep.OPENED, it.id, platform.box(it).toLong())
    }
    val length = data.drafts[args.number()]?.length ?: 0
    log.add(LabArea.SEND, LabStep.VERIFIED, DRAFT, length.toLong())
}

/** Reads a built status report as this Android version does: DELIVERY_RESULT, id = what it means. */
private fun status(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    val pdu =
        args
            .getString("pdu")
            .orEmpty()
            .chunked(2)
            .map { it.toInt(HEX).toByte() }
            .toByteArray()
    val status = reportStatus(pdu, "3gpp")
    log.add(LabArea.SEND, LabStep.DELIVERY_RESULT, deliveryOf(status).ordinal.toLong(), status.toLong())
}

private fun flag(read: () -> String?): Long =
    runCatching { if (read().isNullOrBlank()) 0L else 1L }.getOrDefault(NOT_READABLE)

// A missing permission shows as "not readable".
@SuppressLint("MissingPermission", "HardwareIds")
private fun ownNumber(
    manager: SubscriptionManager,
    sim: SubscriptionInfo,
): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        manager.getPhoneNumber(sim.subscriptionId)
    } else {
        @Suppress("DEPRECATION")
        sim.number
    }

/** Whether the SIM's country and own number can be read: 1 or 0, never the value. */
@SuppressLint("MissingPermission")
private fun sims(
    context: Context,
    args: Bundle,
    log: LabLog,
) {
    val allowed = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
    val manager = context.getSystemService(SubscriptionManager::class.java)
    val sims = if (allowed) manager?.activeSubscriptionInfoList.orEmpty() else emptyList()
    val sim = sims.firstOrNull()
    log.add(LabArea.PROBE, LabStep.FOUND, SIM_COUNT, if (allowed) sims.size.toLong() else NOT_READABLE)
    log.add(LabArea.PROBE, LabStep.FOUND, SIM_COUNTRY, flag { sim?.countryIso })
    log.add(LabArea.PROBE, LabStep.FOUND, SIM_OWN_NUMBER, flag { sim?.let { ownNumber(manager!!, it) } })
    val telephony = context.getSystemService(TelephonyManager::class.java)
    log.add(LabArea.PROBE, LabStep.FOUND, NETWORK_SIM_COUNTRY, flag { telephony?.simCountryIso })
}

val sendCommands: List<LabCommand> =
    listOf(
        SendCommand("send-reset", ::reset),
        SendCommand("send-config", ::configure),
        SendCommand("send-draft", ::draft),
        SendCommand("send", ::send),
        SendCommand("send-state", ::state),
        SendCommand("send-status", ::status),
        SendCommand("send-sim", ::sims),
    )
