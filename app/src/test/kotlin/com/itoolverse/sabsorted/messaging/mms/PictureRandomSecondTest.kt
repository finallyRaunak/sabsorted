package com.itoolverse.sabsorted.messaging.mms

import org.junit.Test

private const val FIRST_SEED = 60
private const val SEEDS = 60

/** More seeds of [RandomRun], apart so that no class is slow. */
class PictureRandomSecondTest {
    @Test
    fun nothingGoesTwiceAndNothingIsLost() {
        (FIRST_SEED until FIRST_SEED + SEEDS).forEach { seed -> PictureWorld().use { RandomRun(it, seed).play() } }
    }
}
