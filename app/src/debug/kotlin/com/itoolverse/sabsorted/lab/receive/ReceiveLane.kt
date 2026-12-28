// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SubscriptionManager
import com.itoolverse.sabsorted.lab.LabFlags
import com.itoolverse.sabsorted.lab.LabRole
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.labDirectory
import com.itoolverse.sabsorted.lab.labFlags
import com.itoolverse.sabsorted.lab.labLog
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** The value of a PROCESS_START line: what first used the receive path in the process. */
internal object StartedBy {
    const val DELIVERY = 1L
    const val ANNOUNCEMENT = 2L
    const val SYSTEM = 3L
    const val COMMAND = 4L
    const val APP = 5L
}

/** What one process remembers. */
private object ProcessMemory {
    val inHand = InHand()
    val arrivals = ArrivalTimes()
    val kept = KeptDeliveries()
    val copied = LastCopies()
    val started = AtomicBoolean()
    val recovered = AtomicBoolean()
    val opening = OpeningRecovery()
}

/**
 * Recovery for a person who opens the app: each time, so that a held message comes back, but one at
 * a time. A call made while one runs is dropped.
 */
class OpeningRecovery {
    private val running = AtomicBoolean()

    fun run(recovery: () -> Unit) {
        if (!running.compareAndSet(false, true)) return
        try {
            recovery()
        } finally {
            running.set(false)
        }
    }
}

/** The receive path put together. Making one touches no disk. */
internal class ReceiveLane(
    context: Context,
) {
    private val context = context.applicationContext
    private val directory = labDirectory(this.context)
    private val smsStore = AndroidSmsStore(this.context)
    private val alerts = labAlerts(this.context)
    val store: SmsStore get() = smsStore
    val flags = labFlags(this.context)
    val log = labLog(this.context)
    val held = HeldFiles(File(directory, "incoming_hold"))
    val reserve = ReserveFile(File(directory, "reserve"))
    val floor = AlertFloor(File(directory, "alert_floor"))
    val secondFlags = LabFlags(File(directory, "second"), log)
    val inHand get() = ProcessMemory.inHand
    val arrivals get() = ProcessMemory.arrivals

    fun isRoleHeld() = LabRole(context).isHeld()

    fun alerts(protect: Boolean) = labAlerts(context, protect)

    /** How many notifications of the app are up, without Android's own group summary. */
    fun showing() = AndroidNotifications(context).showing().size

    fun handle(sms: IncomingSms) {
        if (handler().handle(sms) { ProcessMemory.copied.add(sms, it) } > 0) ProcessMemory.kept.add(sms)
    }

    /** The message announced by SMS_RECEIVED, after its delivery or in place of a dead one. */
    fun announced(sms: IncomingSms) {
        SecondChance(
            store,
            held,
            reserve,
            handler(),
            ProcessMemory.kept,
            ProcessMemory.copied,
            secondFlags,
            log,
            System::currentTimeMillis,
            ::isRoleHeld,
        ).received(sms)
    }

    private fun handler() =
        IncomingHandler(
            store,
            held,
            reserve,
            alerts,
            flags,
            log,
            System::currentTimeMillis,
            floor,
            ProcessMemory.inHand,
            ProcessMemory.arrivals,
        )

    fun started(by: Long) {
        if (ProcessMemory.started.compareAndSet(false, true)) log.note(LabStep.PROCESS_START, value = by)
    }

    fun recover() {
        ProcessMemory.recovered.set(true)
        Recovery(
            store,
            held,
            reserve,
            alerts,
            flags,
            log,
            System::currentTimeMillis,
            floor,
            ProcessMemory.inHand,
            ::isRoleHeld,
        ).run()
    }

    fun recoverOnce() {
        if (ProcessMemory.recovered.compareAndSet(false, true)) recover()
    }

    /**
     * Runs [work] off the main thread once the caller has returned. A broadcast is not held open
     * for it: the next message, perhaps a code, waits behind an open one.
     */
    fun later(work: ReceiveLane.() -> Unit) {
        thread { work() }
    }
}

/** The app's screen was started: what was left undone, or refused, is done now. */
internal fun openReceiveLane(context: Context) {
    val lane = ReceiveLane(context)
    lane.later {
        started(StartedBy.APP)
        // Also in a process that has recovered already. Messages in hand are left alone.
        ProcessMemory.opening.run(::recover)
    }
}

/** The message of a delivery, its parts joined, or null if it cannot be read. */
internal fun incomingSms(intent: Intent): IncomingSms? =
    runCatching {
        val parts =
            Telephony.Sms.Intents
                .getMessagesFromIntent(intent)
                .filterNotNull()
        val first = parts.first()
        IncomingSms(
            sender = first.displayOriginatingAddress.orEmpty(),
            body = parts.joinToString("") { it.displayMessageBody.orEmpty() },
            arrivedAt = 0,
            sentAt = first.timestampMillis,
            subId =
                intent.getIntExtra(
                    SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX,
                    intent.getIntExtra("subscription", -1),
                ),
        )
    }.getOrNull()
