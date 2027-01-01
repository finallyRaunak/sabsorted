package com.itoolverse.sabsorted.di

import com.itoolverse.sabsorted.messaging.hand.Step
import com.itoolverse.sabsorted.messaging.receive.StartStepName
import dagger.Lazy
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LongWorkTest {
    private val reached = mutableListOf<Throwable>()
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, error -> reached += error },
        )

    private fun <T> failing(error: () -> Throwable) = Lazy<T> { throw error() }

    private fun long(error: () -> Throwable) = LongWork(scope, failing(error), failing(error), failing(error))

    private val steps = listOf(StartStepName.REMOVALS, StartStepName.RESTORE, StartStepName.BACKUPS)

    @Test
    fun anErrorThatEndsTheProcessIsNotedUnderItsStep() {
        steps.forEach { long { OutOfMemoryError() }.begin(it) }

        assertEquals(steps.map { it.word }, reached.map(Step::of))
    }

    @Test
    fun anExceptionEndsOnlyItsStep() {
        steps.forEach { long { IllegalStateException() }.begin(it) }

        assertTrue(reached.isEmpty())
    }
}
