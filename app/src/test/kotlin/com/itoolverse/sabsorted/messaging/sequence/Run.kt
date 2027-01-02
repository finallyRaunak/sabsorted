// A run of one seed, and a failing one made as short as it goes.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.messaging.receive.StartReason

internal fun World.play(steps: List<Step>): Fault? =
    try {
        entry { launch { start.run(StartReason.PROCESS) } }
        if (long != null) background { process.long!!.backups.turnOn() }
        steps.forEach {
            act(it)
            checkStep()
        }
        heal()
        checkEnd()
        null
    } catch (fault: Fault) {
        fault
    } catch (
        @Suppress("TooGenericExceptionCaught") thrown: Exception,
    ) {
        Fault("thrown ${thrown.javaClass.simpleName}", thrown.stackTraceToString().take(3_000))
    } catch (
        @Suppress("TooGenericExceptionCaught") thrown: Error,
    ) {
        Fault("thrown ${thrown.javaClass.simpleName}", thrown.stackTraceToString().take(3_000))
    }

internal fun run(
    seed: Int,
    steps: List<Step>,
    isLong: Boolean = false,
): Fault? = World(seed, isLong).use { it.play(steps) }

internal fun story(
    seed: Int,
    steps: List<Step>,
    isLong: Boolean = false,
): String =
    World(seed, isLong).use {
        val fault = it.play(steps)
        "seed $seed, ${steps.size} steps: ${fault?.law}: ${fault?.message}\n$steps\n${it.trace}"
    }

/** Leaves out steps while the same law still breaks. */
internal fun shrink(
    seed: Int,
    law: String,
    steps: List<Step>,
    isLong: Boolean = false,
): List<Step> {
    var kept = steps
    var size = kept.size / 2
    while (size >= 1) {
        var at = 0
        while (at < kept.size) {
            val fewer = kept.filterIndexed { index, _ -> index !in at until at + size }
            if (run(seed, fewer, isLong)?.law == law) kept = fewer else at += size
        }
        size /= 2
    }
    return kept
}
