// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import androidx.annotation.RequiresApi

/**
 * The Lab takes the SMS role, sends and writes to Android's store only on an emulator, so that
 * it can never touch the messages on a phone. Every such action must ask here first.
 */
fun isLabEmulator(hardware: String = Build.HARDWARE): Boolean = hardware == "ranchu" || hardware == "goldfish"

/** The role of the SMS app. */
class LabRole(
    context: Context,
) {
    private val context = context.applicationContext

    fun isHeld(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            roleManager().isRoleHeld(RoleManager.ROLE_SMS)
        } else {
            Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
        }

    /** Opens Android's own question. Start it for a result. */
    fun requestIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            roleManager().createRequestRoleIntent(RoleManager.ROLE_SMS)
        } else {
            Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, context.packageName)
        }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun roleManager() = context.getSystemService(RoleManager::class.java)
}
