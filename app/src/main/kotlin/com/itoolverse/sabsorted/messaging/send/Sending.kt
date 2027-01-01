package com.itoolverse.sabsorted.messaging.send

/** An answer from an alert or the call screen. The draft of the chat is left as it is. */
class Reply(
    val chatKey: String,
    val recipients: List<String>,
    val body: String,
    val subId: Int?,
) {
    override fun toString() = "Reply(content hidden)"
}

/** [KEPT]: not sent, and the text is in the chat. */
enum class ReplyEnd { HANDED_ON, KEPT, LOST }

sealed interface SimAnswer {
    data class Use(
        val subId: Int,
    ) : SimAnswer

    data object Ask : SimAnswer

    /** The SIM chosen for the chat is not in the phone. No other takes its place. */
    data object Gone : SimAnswer
}

/** Which request a result answers. Ids only. */
data class ResultAddress(
    val send: Long,
    val attempt: Int,
    val part: Int,
    val isDelivery: Boolean,
)

interface Sending {
    suspend fun reply(reply: Reply): ReplyEnd

    suspend fun simFor(chatKey: String): SimAnswer

    suspend fun result(
        address: ResultAddress,
        code: Int,
        error: Int?,
    )

    /** [status] as in the report, negative when it could not be read. */
    suspend fun delivery(
        address: ResultAddress,
        status: Int,
    )

    /** Settles what an ended process left. Hands nothing to Android. */
    suspend fun recover()
}
