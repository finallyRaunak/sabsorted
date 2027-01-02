package com.itoolverse.sabsorted.data.store

import android.content.Context
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** [RemovingStore] over Android's telephony provider. What an error says is dropped, as it could quote a message. */
class AndroidRemovingStore(
    context: Context,
    private val access: SmsAccess,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : RemovingStore {
    private val resolver = context.applicationContext.contentResolver

    override suspend fun guard(ref: MessageRef): RowGuard? =
        asked(null) {
            if (ref.kind == MessageKind.SMS) {
                RowGuard()
            } else {
                val columns = (listOf("_id") + GUARD_COLUMNS).toTypedArray()
                resolver
                    .rows(MMS_URI, columns, "_id=${ref.id}", null) { row ->
                        RowGuard(GUARD_COLUMNS.associateWith { row.text(it) })
                    }.singleOrNull()
            }
        }

    override suspend fun delete(
        message: StoredMessage,
        guard: RowGuard,
    ): Boolean =
        asked(false) {
            val uri = if (message.ref.kind == MessageKind.SMS) SMS_URI else MMS_URI
            val (selection, arguments) = removalSelection(message, guard)
            resolver.delete(uri, selection, arguments.toTypedArray()) == 1
        }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message could quote a message.
    private suspend fun <T> asked(
        otherwise: T,
        work: () -> T,
    ): T =
        withContext(dispatcher) {
            try {
                if (access.isReady()) work() else otherwise
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                otherwise
            }
        }
}
