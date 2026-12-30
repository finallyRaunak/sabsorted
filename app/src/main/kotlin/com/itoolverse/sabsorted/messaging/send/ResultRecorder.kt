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

    /** At each start, without the send lock: what has waited too long for a result. Hands nothing over. */
    suspend fun settle()
}

/** Records nothing: every send keeps the state the send steps gave it. */
object NoResults : ResultRecorder {
    override suspend fun result(
        address: ResultAddress,
        code: Int,
        error: Int?,
    ) = Unit

    override suspend fun delivery(
        address: ResultAddress,
        status: Int,
    ) = Unit

    override suspend fun handedOver(sendId: Long) = Unit

    override suspend fun settle() = Unit
}
