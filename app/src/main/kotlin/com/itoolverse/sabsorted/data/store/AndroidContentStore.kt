package com.itoolverse.sabsorted.data.store

import android.annotation.SuppressLint
import android.content.Context
import android.telephony.SubscriptionManager
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException

/** [ContentStore] over Android's telephony provider. */
class AndroidContentStore(
    context: Context,
    private val access: SmsAccess,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ContentStore {
    private val context = context.applicationContext
    private val resolver = this.context.contentResolver

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message could quote a message.
    override suspend fun parts(messageId: Long): StoreAnswer<List<ContentPart>> =
        withContext(dispatcher) {
            if (!access.isReady()) return@withContext StoreAnswer.NoAccess
            val answer =
                try {
                    val uri = "content://mms/$messageId/part".toUri()
                    val rows = resolver.rows(uri, CONTENT_PART_COLUMNS, null, null) { it.copied(CONTENT_PART_COLUMNS) }
                    StoreAnswer.Rows(contentParts(rows))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Exception) {
                    StoreAnswer.Failed
                }
            if (access.isReady()) answer else StoreAnswer.NoAccess
        }

    override fun open(part: ContentPart): InputStream? =
        part.text?.toByteArray()?.inputStream() ?: resolver.openInputStream("content://mms/part/${part.id}".toUri())

    // Without the permission the call throws, and the message is then copied without its SIM.
    @SuppressLint("MissingPermission")
    override suspend fun sim(subId: Int): SimPlace? =
        withContext(dispatcher) {
            runCatching {
                val manager = context.getSystemService(SubscriptionManager::class.java)
                manager?.getActiveSubscriptionInfo(subId)?.let { info ->
                    SimPlace(info.simSlotIndex.takeIf { it >= 0 }, info.displayName?.toString()?.ifEmpty { null })
                }
            }.getOrNull()
        }
}
