package com.itoolverse.sabsorted.di

import com.itoolverse.sabsorted.backup.run.Backups
import com.itoolverse.sabsorted.messaging.receive.StartStepName
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The long work on messages, at a start of the process. Nothing waits for it: a received message may be next, and
 * what fails is done at a later start.
 */
class LongWork(
    private val app: CoroutineScope,
    private val backups: Lazy<Backups>,
) {
    fun begin(step: StartStepName) {
        app.launch {
            quietly(Unit) {
                if (step == StartStepName.BACKUPS) backups.get().atStart()
            }
        }
    }
}
