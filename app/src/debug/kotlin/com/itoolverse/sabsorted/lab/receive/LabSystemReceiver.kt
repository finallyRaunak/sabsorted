// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

private val ACTIONS =
    setOf(
        Intent.ACTION_BOOT_COMPLETED,
        Telephony.Sms.Intents.ACTION_EXTERNAL_PROVIDER_CHANGE,
        Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED,
        Intent.ACTION_MY_PACKAGE_REPLACED,
        Intent.ACTION_TIME_CHANGED,
    )

/** Boot, store and default-app changes, updates and clock changes. */
class LabSystemReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action !in ACTIONS) return
        val lane = ReceiveLane(context)
        lane.started(StartedBy.SYSTEM)
        val roleChanged = intent.action == Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED
        // Role gained: what arrived while another app was the SMS app never alerts.
        if (roleChanged && lane.isRoleHeld()) survive { lane.floor.set(System.currentTimeMillis()) }
        lane.later {
            if (roleChanged) survive { reserve.prepare() }
            recoverOnce()
        }
    }
}
