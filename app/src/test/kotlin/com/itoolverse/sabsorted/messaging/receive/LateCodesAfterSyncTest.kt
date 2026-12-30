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

class LateCodesAfterSyncTest {
    private val scheduler = TestCoroutineScheduler()
    private val asked = mutableListOf<Collection<MessageRef>?>()
    private val thrown = mutableListOf<Throwable>()
    private var fails = false

    private val hook =
        LateCodesAfterSync(
            CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, failed -> thrown.add(failed) }),
            StandardTestDispatcher(scheduler),
        ) {
            object : AfterSorting {
                override suspend fun run(refs: Collection<MessageRef>?) {
                    check(!fails) { "made-up failure" }
                    asked.add(refs)
                }
            }
        }

    @Test
    fun itReturnsAtOnceAndPassesTheRefsOn() {
        hook.sorted(listOf(REF))
        assertEquals(emptyList<Any>(), asked)

        scheduler.advanceUntilIdle()

        assertEquals(listOf<Collection<MessageRef>?>(listOf(REF)), asked)
    }

    @Test
    fun aCheckThatFailsThrowsNothing() {
        fails = true

        hook.sorted(listOf(REF))
        scheduler.advanceUntilIdle()

        assertEquals(emptyList<Throwable>(), thrown)
    }
}
