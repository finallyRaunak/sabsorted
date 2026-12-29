// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.itoolverse.sabsorted.lab.LabStep

/** An SMS delivered to the SMS app. It is stored on this thread, before anything else. */
class LabSmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val sms = incomingSms(intent)
        val lane = ReceiveLane(context)
        if (sms == null) {
            lane.log.note(LabStep.ERROR, value = ReceiveError.UNREADABLE_DELIVERY)
        } else {
            lane.handle(sms)
        }
        lane.started(StartedBy.DELIVERY)
        lane.later { recoverOnce() }
    }
}
