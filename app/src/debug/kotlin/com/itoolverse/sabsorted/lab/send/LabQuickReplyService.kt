// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.widget.Toast
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.labLog

/** The ids of the two records about what a quick reply's intent carried. */
private const val NAMES_SUBSCRIPTION = 5L
private const val NAMES_SLOT = 6L

private val SUBSCRIPTION_EXTRAS = listOf("android.telephony.extra.SUBSCRIPTION_INDEX", "subscription")
private val SLOT_EXTRAS = listOf("android.telephony.extra.SLOT_INDEX", "slot", "simSlot")

/** A quick reply to a call. The choice on the call screen is the tap, and there is no undo time. */
class LabQuickReplyService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent != null) reply(intent)
        stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun reply(intent: Intent) {
        val log = labLog(this)
        val subscription = SUBSCRIPTION_EXTRAS.firstOrNull { intent.hasExtra(it) }
        log.add(LabArea.PROBE, LabStep.FOUND, NAMES_SUBSCRIPTION, if (subscription != null) 1 else 0)
        log.add(LabArea.PROBE, LabStep.FOUND, NAMES_SLOT, if (SLOT_EXTRAS.any { intent.hasExtra(it) }) 1 else 0)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val number = addressedNumber(intent.data?.schemeSpecificPart)
        val sender = LabSend.sender(this)
        val subId = subscription?.let { intent.getIntExtra(it, -1) } ?: -1
        // The screen that asked is gone, so a reply that did not go is said aloud.
        when (sender.reply(number, text, subId)) {
            ReplyEnd.HANDED_ON -> Unit
            ReplyEnd.KEPT -> say(R.string.lab_send_reply_kept)
            ReplyEnd.LOST -> say(R.string.lab_send_reply_lost)
        }
        // After the message in hand, as for one that is received.
        LabSend.recoverOnce(this)
    }

    private fun say(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
