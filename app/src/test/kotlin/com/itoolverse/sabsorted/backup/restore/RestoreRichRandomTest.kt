// The random test over pictures, messages that were not sent, rules and lost answers.

package com.itoolverse.sabsorted.backup.restore

import org.junit.Rule
import org.junit.Test

private const val ROUNDS = 10

class RestoreRichRandomTest {
    @get:Rule
    internal val world = RestoreWorld()

    @Test
    fun theLawsHoldWithPicturesSendsAndRulesToo() = world.run { RandomRestores(world, isRich = true).run(ROUNDS) }
}
