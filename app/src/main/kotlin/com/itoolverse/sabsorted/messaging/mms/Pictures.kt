package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageRef

/** What became of the notice of a picture message. */
sealed interface NoticeEnd {
    class Saved(
        val ref: MessageRef,
        val sender: String?,
        val dateMs: Long,
    ) : NoticeEnd

    /** The same notice is waiting already. */
    data object Repeat : NoticeEnd

    class Held(
        val fileId: String,
        val sender: String?,
        val isReadable: Boolean,
    ) : NoticeEnd

    class NotKept(
        val sender: String?,
        val isReadable: Boolean,
    ) : NoticeEnd

    /** A delivery report or another push message. */
    data object NotANotice : NoticeEnd
}

fun interface NoticeReceive {
    /** Saves or holds it. Opens no database and never throws. */
    fun save(
        bytes: ByteArray,
        subId: Int?,
        arrivedAtMs: Long,
    ): NoticeEnd
}

interface Pictures {
    /** Goes on with what an ended process left. */
    suspend fun recover()

    suspend fun fetch(
        notice: MessageRef,
        byPerson: Boolean,
    )
}
