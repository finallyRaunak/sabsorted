package com.itoolverse.sabsorted.messaging.hand

import kotlin.math.abs

/**
 * Whether the app keeps to receiving and finishing what it began, because it ended itself twice within minutes.
 * Decided once, when the process starts. An update starts with a clean slate.
 */
class ReducedState(
    private val record: EndRecordFile,
    clock: () -> Long,
    appVersion: Long,
    bootCount: () -> Int,
    elapsed: () -> Long,
) {
    private val ends = record.ends().filter { it.appVersion == appVersion }

    @Volatile
    var isOn: Boolean = startsReduced(clock(), bootCount(), elapsed())
        private set

    /** True for a step that itself ended the process twice, while the state is on. */
    fun leavesOut(step: String): Boolean = isOn && step.isNotEmpty() && step != Step.RECEIVING && failedTwice(step)

    fun tryAgain() {
        record.clear()
        isOn = false
    }

    /** True once after an end, for the line that says the app closed because of an error. */
    fun takeNotice(): Boolean = record.takeNotice()

    private fun failedTwice(step: String): Boolean {
        val failed = ends.filter { it.step == step }
        return failed.indices.any { later ->
            (0 until later).any { within(failed[it], failed[later], LASTS_MS) }
        }
    }

    private fun startsReduced(
        nowMs: Long,
        boot: Int,
        elapsedMs: Long,
    ): Boolean =
        ends.zipWithNext().any { (first, second) ->
            within(first, second, CLOSE_MS) && !isOver(second, nowMs, boot, elapsedMs)
        }

    /**
     * By the clock, taken either way round so that one set far back does not keep the state for as long. Also by
     * time since boot, which a changed clock does not touch: after a later boot, all of it has passed since [end].
     */
    private fun isOver(
        end: End,
        nowMs: Long,
        boot: Int,
        elapsedMs: Long,
    ): Boolean {
        val running = if (end.bootCount == boot) elapsedMs - end.elapsedMs else elapsedMs
        return abs(nowMs - end.atMs) >= LASTS_MS || running >= LASTS_MS
    }

    /** By the clock, or by time since boot when both ends are of the same boot. */
    private fun within(
        first: End,
        second: End,
        limitMs: Long,
    ): Boolean =
        abs(second.atMs - first.atMs) <= limitMs ||
            (first.bootCount == second.bootCount && second.elapsedMs - first.elapsedMs in 0..limitMs)

    private companion object {
        const val CLOSE_MS = 5 * 60 * 1_000L
        const val LASTS_MS = 24 * 60 * 60 * 1_000L
    }
}
