package com.itoolverse.sabsorted.messaging.send

/** What happens to a send after Android has it. */
interface ResultRecorder {
    suspend fun result(
        address: ResultAddress,
        code: Int,
        error: Int?,
    )

    suspend fun delivery(
        address: ResultAddress,
        status: Int,
    )

    /** Called under the send lock, which it must not take, after [sendId] was handed to Android. */
    suspend fun handedOver(sendId: Long)

    /**
     * Called under the send lock before another try of [sendId], so that a result stored but not yet worked into
     * the state is not missed.
     */
    suspend fun bringUpToDate(sendId: Long)

    /** At each start and when the wait ends, without the send lock. Hands nothing over. */
    suspend fun settle()
}
