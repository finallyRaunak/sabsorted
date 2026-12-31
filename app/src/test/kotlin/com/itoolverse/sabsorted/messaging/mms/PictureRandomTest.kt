package com.itoolverse.sabsorted.messaging.mms

import org.junit.Test

private const val FIRST_SEED = 0
private const val SEEDS = 60

/** The first seeds of [RandomRun]. */
class PictureRandomTest {
    @Test
    fun nothingGoesTwiceAndNothingIsLost() {
        (FIRST_SEED until FIRST_SEED + SEEDS).forEach { seed -> PictureWorld().use { RandomRun(it, seed).play() } }
    }
}
