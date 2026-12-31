// What the data layer tells of sorted messages, passed on to the checks that may change an alert.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.sync.SortedRows
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** A rebuild brings codes to light and changes no alert. */
class AfterSync(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val lateCodes: () -> AfterSorting,
    private val updates: () -> AfterSorting,
) : SortedRows {
    // What was not told of here is found by the next start's check of all codes.
    override fun sorted(
        refs: List<MessageRef>,
        isRebuild: Boolean,
    ) {
        run(lateCodes, refs)
        if (!isRebuild) run(updates, refs)
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
    private fun run(
        step: () -> AfterSorting,
        refs: List<MessageRef>,
    ) = scope.launch(io) {
        try {
            step().run(refs)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            return@launch
        }
    }
}
