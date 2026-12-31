package com.itoolverse.sabsorted.messaging.send

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Runs each request after the one before it has ended. Asked from one thread. */
class InTurn(
    private val scope: CoroutineScope,
) {
    private var last: Job? = null

    fun run(work: suspend () -> Unit): Job {
        val before = last
        val next =
            scope.launch {
                before?.join()
                work()
            }
        last = next
        return next
    }
}
