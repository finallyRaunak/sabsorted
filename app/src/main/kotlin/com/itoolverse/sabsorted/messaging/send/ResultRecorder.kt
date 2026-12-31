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

    /**
     * Called under the send lock before Android is called, so that a wait is arranged even if the process ends
     * there. Waits for nothing.
     */
    fun handingOver()

    /** Called under the send lock when Android was not called after [handingOver]. */
    suspend fun notHandedOver()

    /** Called under the send lock, which it must not take, after [sendId] was handed to Android. */
    suspend fun handedOver(sendId: Long)

    /**
     * Called under the send lock before another try of [sendId], so that a result stored but not yet worked into
     * the state is not missed. False when there must be no other try: what is stored cannot be read or worked
     * out, or a success of this send could not be written yet.
     */
    suspend fun bringUpToDate(sendId: Long): Boolean

    /**
     * Whether a success of [sendId] is here that is not written yet. Asked inside the transaction that commits
     * another try, before it writes anything: one can arrive after [bringUpToDate].
     */
    fun holdsSuccess(sendId: Long): Boolean

    /** At each start and when the wait ends, without the send lock. Hands nothing over. */
    suspend fun settle()
}
