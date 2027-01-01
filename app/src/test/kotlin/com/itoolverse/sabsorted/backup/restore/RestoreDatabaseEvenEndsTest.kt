// As [RestoreEndsTest], for every even step of the databases.

package com.itoolverse.sabsorted.backup.restore

import org.junit.Rule
import org.junit.Test

class RestoreDatabaseEvenEndsTest {
    @get:Rule
    internal val world = RestoreWorld()

    @Test
    fun anEndAtAnyStepOfTheDatabases() {
        world.endAtEveryOther(first = 2)
    }
}
