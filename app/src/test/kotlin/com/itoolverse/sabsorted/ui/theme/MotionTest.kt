package com.itoolverse.sabsorted.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class MotionTest {
    @Test
    fun `nothing moves when the phone's animations are off`() = check(0, 0, motionFor(0f, batterySaver = false))

    @Test
    fun `nothing moves in battery saver`() = check(0, 0, motionFor(1f, batterySaver = true))

    // Compose stretches durations by the animator scale itself.
    @Test
    fun `otherwise the two durations are the design's`() {
        listOf(0.5f, 1f, 10f).forEach { check(180, 240, motionFor(it, batterySaver = false)) }
    }

    private fun check(
        quick: Int,
        standard: Int,
        motion: Motion,
    ) = assertEquals(quick to standard, motion.quickMillis to motion.standardMillis)
}
