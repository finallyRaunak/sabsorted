package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Test

private val REF = MessageRef(MessageKind.SMS, 1)

class AfterSyncTest {
    private val scheduler = TestCoroutineScheduler()
    private val asked = mutableListOf<String>()
    private val thrown = mutableListOf<Throwable>()
    private var fails = false

    private fun step(name: String) =
        AfterSorting { refs ->
            check(!fails) { "made-up failure" }
            asked.add("$name $refs")
        }

    private val hook =
        AfterSync(
            CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, failed -> thrown.add(failed) }),
            StandardTestDispatcher(scheduler),
            { step("codes") },
            { step("updates") },
        )

    @Test
    fun itReturnsAtOnceAndPassesAnArrivalToBoth() {
        hook.sorted(listOf(REF), false)
        assertEquals(emptyList<String>(), asked)

        scheduler.advanceUntilIdle()

        assertEquals(listOf("codes ${listOf(REF)}", "updates ${listOf(REF)}"), asked)
    }

    @Test
    fun aRebuildChangesNoAlert() {
        hook.sorted(listOf(REF), true)
        scheduler.advanceUntilIdle()

        assertEquals(listOf("codes ${listOf(REF)}"), asked)
    }

    @Test
    fun aCheckThatFailsThrowsNothing() {
        fails = true

        hook.sorted(listOf(REF), false)
        scheduler.advanceUntilIdle()

        assertEquals(emptyList<Throwable>(), thrown)
    }
}
