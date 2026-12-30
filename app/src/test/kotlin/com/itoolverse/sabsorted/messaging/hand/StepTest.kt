package com.itoolverse.sabsorted.messaging.hand

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class StepTest {
    private fun thrownBy(work: () -> Unit): Throwable = runCatching(work).exceptionOrNull()!!

    @Test
    fun theResultOfAStepIsHandedBack() {
        assertEquals(4, Step.running("search") { 4 })
    }

    @Test
    fun anErrorKeepsTheNameOfTheInnermostStep() {
        val error = thrownBy { Step.running("import") { Step.running("search") { error("made up") } } }

        assertEquals("search", Step.of(error))
    }

    @Test
    fun aWrappedErrorKeepsTheName() {
        val error = thrownBy { Step.running("backup") { error("made up") } }

        assertEquals("backup", Step.of(RuntimeException(error)))
    }

    @Test
    fun anErrorOutsideEveryStepHasNoName() {
        assertEquals("", Step.of(IllegalStateException()))
    }

    @Test
    fun stepsThatSuspendAtOnceKeepTheirOwnNames() =
        runTest {
            val first = CompletableDeferred<Unit>()
            val second = CompletableDeferred<Unit>()
            supervisorScope {
                val pictures =
                    async {
                        Step.running("pictures") {
                            first.await()
                            error("made up")
                        }
                    }
                val sending =
                    async {
                        Step.running("sending") {
                            second.await()
                            error("made up")
                        }
                    }
                testScheduler.runCurrent()

                first.complete(Unit)
                assertEquals("pictures", Step.of(runCatching { pictures.await() }.exceptionOrNull()!!))
                second.complete(Unit)
                assertEquals("sending", Step.of(runCatching { sending.await() }.exceptionOrNull()!!))
            }
        }
}
