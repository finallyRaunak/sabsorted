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
) {
    private val ends = record.ends().filter { it.appVersion == appVersion }

    var isOn: Boolean = startsReduced(clock())
        private set

    /** True for a step that itself ended the process twice, while the state is on. */
    fun leavesOut(step: String): Boolean =
        isOn && step.isNotEmpty() && step != Step.RECEIVING && ends.count { it.step == step } >= 2

    fun tryAgain() {
        record.clear()
        isOn = false
    }

    /** True once after an end, for the line that says the app closed because of an error. */
    fun takeNotice(): Boolean = record.takeNotice()

    // The age is taken either way round, so that a clock set far back does not keep the state for as long.
    private fun startsReduced(nowMs: Long): Boolean =
        ends.zipWithNext().any { (first, second) ->
            abs(nowMs - second.atMs) < LASTS_MS && close(first, second)
        }

    /** By the clock, or by time since boot, which a changed clock does not touch but a restart sets back. */
    private fun close(
        first: End,
        second: End,
    ): Boolean =
        abs(second.atMs - first.atMs) <= CLOSE_MS ||
            second.elapsedMs - first.elapsedMs in 0..CLOSE_MS

    private companion object {
        const val CLOSE_MS = 5 * 60 * 1_000L
        const val LASTS_MS = 24 * 60 * 60 * 1_000L
    }
}
