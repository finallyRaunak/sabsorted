// What the data layer tells of sorted messages, passed on to the check for late codes.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.sync.SortedRows
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

class LateCodesAfterSync(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val lateCodes: () -> AfterSorting,
) : SortedRows {
    // A code that was not told of here is found by the next start's check of all of them.
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
    override fun sorted(refs: List<MessageRef>) {
        scope.launch(io) {
            try {
                lateCodes().run(refs)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                return@launch
            }
        }
    }
}
