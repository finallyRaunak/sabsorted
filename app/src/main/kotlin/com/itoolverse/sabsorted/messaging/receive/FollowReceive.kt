// Step 7 of receiving: all that follows the alert.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** Returns at once. [scope] is the application's, whose uncaught errors end the process as any other. */
class FollowReceive(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val creator: CreatorCheck,
    private val start: () -> MessagingStart,
) : AfterReceive {
    override fun run(ref: MessageRef?) {
        scope.launch(io) {
            ref?.let { readBack(it) }
            start().received(ref)
        }
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
    private suspend fun readBack(ref: MessageRef) {
        try {
            creator.check(ref)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            return
        }
    }
}
