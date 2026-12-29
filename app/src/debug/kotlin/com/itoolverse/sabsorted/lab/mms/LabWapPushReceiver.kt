// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabCrash
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.labLog
import java.io.File
import kotlin.concurrent.thread

private const val RESULT_UNIT = 1_000L
private const val ID_SEGMENT = 1
private const val ATTEMPT_SEGMENT = 2

/** The result of a send as one number: 0 or the error code plus one, times 1000, plus the status. */
internal fun sendValue(
    resultCode: Int,
    httpStatus: Int,
): Long = (if (resultCode == Activity.RESULT_OK) 0L else resultCode + 1L) * RESULT_UNIT + httpStatus

/** A picture message notice delivered to the SMS app, and Android's answers to fetching,
 * sending and acknowledging. */
class LabWapPushReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext
        // The address of an answer: lab-mms:fetch/<notice>/<attempt>, send/<send> or ack/<notice>.
        val segments =
            intent.data
                ?.schemeSpecificPart
                ?.split('/')
                .orEmpty()
        val id = segments.getOrNull(ID_SEGMENT)?.toLongOrNull() ?: 0
        val attempt = segments.getOrNull(ATTEMPT_SEGMENT)?.toIntOrNull() ?: 1
        val status = intent.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 0)
        val code = resultCode
        val work: () -> Unit =
            when (intent.action) {
                Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION -> {
                    val bytes = intent.getByteArrayExtra("data") ?: return
                    val legacy = intent.getIntExtra("subscription", -1)
                    val subId = intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, legacy)
                    ({ pictureMessages(app).onNotice(bytes, subId) })
                }

                ACTION_FETCHED -> {
                    ({ pictureMessages(app).onFetched(id, code, status, attempt) })
                }

                ACTION_SENT -> {
                    (
                        {
                            revoke(app, File(pictureDirectory(app), "send-$id.pdu"))
                            labLog(app).add(LabArea.MMS, LabStep.SENT_RESULT, id, sendValue(code, status))
                        }
                    )
                }

                ACTION_ACKNOWLEDGED -> {
                    (
                        {
                            val file = File(pictureDirectory(app), "ack-$id.pdu")
                            revoke(app, file)
                            file.delete()
                            labLog(app).add(LabArea.MMS, LabStep.DELIVERY_RESULT, id, sendValue(code, status))
                        }
                    )
                }

                else -> {
                    return
                }
            }
        val pending = goAsync()
        thread {
            try {
                runCatching(work).onFailure {
                    if (it is LabCrash) throw it
                    // Its message is not logged: it could quote content.
                    labLog(app).add(LabArea.MMS, LabStep.ERROR, id)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
