// As [RestoreEndsTest], for every odd step of the databases.

package com.itoolverse.sabsorted.backup.restore

import org.junit.Rule
import org.junit.Test

class RestoreDatabaseEndsTest {
    @get:Rule
    internal val world = RestoreWorld()

    @Test
    fun anEndAtAnyStepOfTheDatabases() {
        world.endAtEveryOther(first = 1)
    }
}
