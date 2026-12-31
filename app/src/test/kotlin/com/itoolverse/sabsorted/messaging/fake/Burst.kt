package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.SUMMARY_TAG

private const val COUNT = 25
private const val KEPT = 5
private const val STEP_MS = 10L

/**
 * Codes that arrive [everyMs] apart, whatever the poster is at, on a phone that keeps five and has no summary:
 * switched off, or with [isUnshowable] one that is on and never listed. Each note takes [markMs].
 */
class Burst(
    private val everyMs: Long,
    isUnshowable: Boolean,
    private val markMs: Long,
) {
    val rig = AlertRig(25)
    val codes = (1L..COUNT).map { code(it, received = it) }

    /** How long after it arrived each was heard, by tag. */
    val heardAfter = mutableMapOf<String, Long>()
    private val arrived = mutableMapOf<String, Long>()
    private var start = 0L

    init {
        rig.android.limit = KEPT
        if (isUnshowable) rig.android.drops = { it == SUMMARY_TAG } else rig.android.off.add("summary")
        rig.android.onSound = { arrived[it.tag]?.let { at -> heardAfter.putIfAbsent(it.tag, rig.clock.now() - at) } }
    }

    private fun arrivesAt(index: Int) = start + index * everyMs

    private fun deliver() {
        while (arrived.size < COUNT && rig.clock.now() >= arrivesAt(arrived.size)) {
            val code: NewAlert = codes[arrived.size]
            arrived[code.key.tag] = rig.clock.now()
            rig.queue(listOf(code))
        }
    }

    fun play(): Burst {
        start = rig.clock.now()
        rig.marks.onSet = { _, _ ->
            repeat((markMs / STEP_MS).toInt()) {
                rig.clock.advance(STEP_MS)
                deliver()
            }
        }
        rig.clock.onPause = ::deliver
        while (arrived.size < COUNT) {
            rig.clock.advance(maxOf(0, arrivesAt(arrived.size) - rig.clock.now()))
            deliver()
            rig.executor.runAll()
            rig.clock.rested()
        }
        rig.executor.runAll()
        return this
    }

    val unheard get() = codes.map { it.key.tag }.filter { it !in heardAfter }

    /** The newest that the phone has no place to show. */
    val newestMissing get() = codes.takeLast(KEPT).map { it.key.tag }.filter { it !in rig.android.tags }
}
