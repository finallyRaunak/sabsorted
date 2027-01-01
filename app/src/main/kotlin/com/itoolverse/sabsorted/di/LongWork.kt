package com.itoolverse.sabsorted.di

import com.itoolverse.sabsorted.backup.run.Backups
import com.itoolverse.sabsorted.messaging.receive.StartStepName
import com.itoolverse.sabsorted.removal.MessageRemoval
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The long work on messages, at a start of the process. Nothing waits for it: a received message may be next, and
 * what fails is done at a later start.
 */
class LongWork(
    private val app: CoroutineScope,
    private val removal: Lazy<MessageRemoval>,
    private val restore: Lazy<RestoreStart>,
    private val backups: Lazy<Backups>,
) {
    fun begin(step: StartStepName) {
        app.launch {
            quietly(Unit) {
                when (step) {
                    StartStepName.REMOVALS -> removal.get().atStart()
                    StartStepName.RESTORE -> restore.get().run()
                    StartStepName.BACKUPS -> backups.get().atStart()
                    else -> Unit
                }
            }
        }
    }
}
