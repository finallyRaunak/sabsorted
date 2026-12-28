// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import com.itoolverse.sabsorted.lab.mms.LabWapPushReceiver
import com.itoolverse.sabsorted.lab.receive.LabSmsDeliverReceiver
import com.itoolverse.sabsorted.lab.receive.LabSmsReceivedReceiver
import com.itoolverse.sabsorted.lab.receive.LabSystemReceiver
import com.itoolverse.sabsorted.lab.send.LabComposeActivity
import com.itoolverse.sabsorted.lab.send.LabQuickReplyService

/**
 * The parts that receive messages or make the app eligible for the SMS role. The manifest switches
 * them off, so that a debug build on a phone is never offered as the SMS app and is never handed a
 * message. Only an emulator switches them on.
 */
object LabComponents {
    internal val all =
        listOf(
            LabSmsDeliverReceiver::class.java,
            LabSmsReceivedReceiver::class.java,
            LabWapPushReceiver::class.java,
            LabQuickReplyService::class.java,
            LabComposeActivity::class.java,
            LabSystemReceiver::class.java,
        )

    /** Returns false, having changed nothing, on anything but an emulator. */
    fun enableOnEmulator(context: Context): Boolean {
        if (!isLabEmulator()) return false
        all.forEach {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context, it),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        return true
    }
}

/** `enable`: for scripts and device tests to run before they ask for the SMS role. */
internal val componentCommands: List<LabCommand> =
    listOf(
        object : LabCommand {
            override val name = "enable"

            // The receiver has switched the parts on before it runs any command.
            override fun run(
                context: Context,
                args: Bundle,
                log: LabLog,
            ) = Unit
        },
    )
