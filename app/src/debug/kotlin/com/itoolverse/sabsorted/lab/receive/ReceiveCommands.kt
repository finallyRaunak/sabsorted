// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import android.content.Context
import android.os.Bundle
import com.itoolverse.sabsorted.lab.KillKind
import com.itoolverse.sabsorted.lab.KillPoint
import com.itoolverse.sabsorted.lab.LabCommand
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import java.util.concurrent.atomic.AtomicInteger

private const val ALERTS_ASKED = 60

/** The ids of the two RESULT lines of `alerts`. */
private const val SETTLED = 1L
private const val SHOWING = 2L

/**
 * Saves [count] made-up messages, the last one with a code, and alerts each as a delivery would.
 * Only what is reported as shown is marked seen. Returns how many.
 */
@Suppress("LongParameterList")
internal fun postMany(
    count: Int,
    store: SmsStore,
    alerts: LabAlerts,
    inHand: InHand,
    arrivals: ArrivalTimes,
    log: LabLog,
    awaitShown: () -> Unit = {},
    clock: () -> Long,
): Int {
    val shown = AtomicInteger()
    repeat(count) { index ->
        val number = index + 1
        val now = clock()
        val body = if (number == count) "Your OTP is 246810. Made up." else "Made-up note number $number"
        val sms = IncomingSms("AX-DEMOCO-S", body, arrivals.next(now), now - number, subId = -1)
        inHand.claim(sms.arrivedAt)
        // Held until the alert is settled, so that recovery leaves the row alone.
        var handedOn = false
        try {
            val id = store.insert(sms, seen = false)
            if (id > 0) {
                handedOn = true
                alerts.postLater(rowTag(id, sms.arrivedAt), sms) { listed ->
                    try {
                        if (listed) {
                            log.note(LabStep.ALERTED, id)
                            store.markSeen(id)
                            shown.incrementAndGet()
                        }
                    } finally {
                        inHand.release(sms.arrivedAt)
                    }
                }
            }
        } finally {
            if (!handedOn) inHand.release(sms.arrivedAt)
        }
    }
    awaitShown()
    return shown.get()
}

/** The ids of the two RESULT lines of `held`. */
private const val HELD_FILES = 1L
private const val RESERVE_ENTRIES = 2L

private class ReceiveCommand(
    override val name: String,
    private val work: ReceiveLane.(Bundle) -> Unit,
) : LabCommand {
    override fun run(
        context: Context,
        args: Bundle,
        log: LabLog,
    ) {
        val lane = ReceiveLane(context)
        lane.started(StartedBy.COMMAND)
        lane.work(args)
    }
}

// The floor is written when the role is first gained. Not every Android version says when that was,
// so the commands that precede an experiment write it if there is none.
private fun ReceiveLane.ensureFloor() {
    if (isRoleHeld()) floor.ensure(System.currentTimeMillis())
}

val receiveCommands: List<LabCommand> =
    listOf(
        // --es point <KillPoint> [--es kind PROCESS|CRASH] [--ez second true]; NONE disarms. With
        // `second`, BEFORE_SAVE is the death during the second broadcast.
        ReceiveCommand("arm") { args ->
            ensureFloor()
            val kind = KillKind.valueOf(args.getString("kind") ?: KillKind.PROCESS.name)
            val point = KillPoint.valueOf(checkNotNull(args.getString("point")) { "lab" })
            (if (args.getBoolean("second")) secondFlags else flags).arm(point, kind)
        },
        // --ez store|file|reserve; a flag not named stays as it is.
        ReceiveCommand("refuse") { args ->
            if (args.containsKey("store")) flags.refuseStore = args.getBoolean("store")
            if (args.containsKey("file")) flags.refuseFile = args.getBoolean("file")
            if (args.containsKey("reserve")) flags.refuseReserve = args.getBoolean("reserve")
        },
        ReceiveCommand("prepare") {
            ensureFloor()
            reserve.prepare()
        },
        ReceiveCommand("recover") { recover() },
        // alerts [--ei count 60] [--ez protect false]
        ReceiveCommand("alerts") { args ->
            ensureFloor()
            val alerts = alerts(protect = args.getBoolean("protect", true))
            val count = args.getInt("count", ALERTS_ASKED)
            val settled =
                postMany(count, store, alerts, inHand, arrivals, log, ::awaitConfirmations, System::currentTimeMillis)
            log.note(LabStep.RESULT, SETTLED, settled.toLong())
            log.note(LabStep.RESULT, SHOWING, showing().toLong())
        },
        ReceiveCommand("held") {
            log.note(LabStep.RESULT, HELD_FILES, held.complete().size.toLong())
            log.note(LabStep.RESULT, RESERVE_ENTRIES, reserve.complete().size.toLong())
        },
    )
