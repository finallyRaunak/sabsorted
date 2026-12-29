// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.itoolverse.sabsorted.lab.LabStep

/** An SMS announced to every app that may read SMS. A second chance to save what a delivery lost. */
class LabSmsReceivedReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val lane = ReceiveLane(context)
        val sms = incomingSms(intent)
        if (sms == null) {
            lane.log.note(LabStep.ERROR, value = ReceiveError.UNREADABLE_DELIVERY)
        } else {
            lane.announced(sms)
        }
        lane.started(StartedBy.ANNOUNCEMENT)
        lane.later { recoverOnce() }
    }
}
