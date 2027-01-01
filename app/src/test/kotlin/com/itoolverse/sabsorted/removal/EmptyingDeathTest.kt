package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.data.sync.SyncWorld
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EmptyingDeathTest {
    @get:Rule(order = 0)
    val sync = SyncWorld()

    @get:Rule(order = 1)
    val folder = TemporaryFolder()

    @Test
    fun `an end at any step of the emptying of the bin`() = everyPoint(sync, folder) { it.removal.emptyDue() }
}
