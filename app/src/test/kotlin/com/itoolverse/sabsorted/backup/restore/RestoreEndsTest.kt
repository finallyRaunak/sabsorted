// Whatever write to the store the process ends at, going on gives the phone of one run without an end.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.data.fake.Died
import com.itoolverse.sabsorted.data.user.OperationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RestoreEndsTest {
    @get:Rule
    internal val world = RestoreWorld()

    @Test
    fun anEndBeforeOrAfterAnyWriteToTheStore() =
        world.run {
            begun()
            sync.keep("begun")
            engine.goOn()
            val clean = outcome()
            val last = adding.steps
            assertEquals(OperationState.DONE, state())

            for (at in 1..last) {
                sync.back("begun")
                fill()
                restart()
                adding = FakeAddingStore(sync.store) { sync.phone.ready }
                restart()
                adding.dieAt = at
                assertTrue("step $at", runCatching { engine.goOn() }.exceptionOrNull() is Died)
                adding.dieAt = Int.MAX_VALUE
                restart()

                engine.goOn()

                assertEquals("ended at store step $at", clean, outcome())
            }
        }
}
