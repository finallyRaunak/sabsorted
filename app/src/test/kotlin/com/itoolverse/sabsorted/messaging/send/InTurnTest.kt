package com.itoolverse.sabsorted.messaging.send

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Test

class InTurnTest {
    private val turns = InTurn(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

    @Test
    fun aRequestThatIsNotOursIsEndedOnlyAfterTheOnesBeforeIt() {
        val gate = CompletableDeferred<Unit>()
        val ended = mutableListOf<Int>()

        turns.run {
            gate.await()
            ended += 1
        }
        turns.run { ended += 2 }
        assertEquals(emptyList<Int>(), ended)
        gate.complete(Unit)

        assertEquals(listOf(1, 2), ended)
    }
}
