// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsMessage
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.labLog

/** `SmsMessage.getStatus()` of a report, or -1 when it cannot be read. */
internal fun reportStatus(
    pdu: ByteArray?,
    format: String?,
): Int =
    runCatching {
        SmsMessage.createFromPdu(pdu, format)?.takeIf { it.isStatusReportMessage }?.status
    }.getOrNull() ?: -1

/** What became of a sent message. The result is written down first, then recovery runs. */
class LabSendResultReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val address = parseResultAddress(intent.dataString) ?: return
        val sender = LabSend.sender(context)
        when (address.kind) {
            ResultKind.SENT -> {
                val error = intent.getIntExtra("errorCode", 0)
                if (error != 0) labLog(context).add(LabArea.PROBE, LabStep.ERROR, address.send, error.toLong())
                sender.result(address, resultCode)
            }

            ResultKind.DELIVERY -> {
                sender.delivery(
                    address,
                    reportStatus(intent.getByteArrayExtra("pdu"), intent.getStringExtra("format")),
                )
            }
        }
        LabSend.recoverOnce(context)
    }
}
