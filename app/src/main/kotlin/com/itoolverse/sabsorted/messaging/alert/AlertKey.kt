package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.model.MessageRef

/** Problems the person is told of. */
enum class ProblemKind {
    UNSENT,
    CHOOSE_SIM,
    STORAGE_REFUSED,
    STORAGE_LOW,
    ROLE_LOST,
    REPLY_LOST,
    UNSENT_MANY,
    BACKUP_FAILED,
    BACKUP_PAUSED,
    BACKUP_OLD,
    BACKUP_SMALLER,
}

/**
 * Which alert it is. [tag] holds ids and times only, as other apps can read it: never a sender, text or print.
 * With the time in it, an alert is never taken for that of another message that got the same id.
 */
sealed interface AlertKey {
    val tag: String

    data class Row(
        val ref: MessageRef,
        val arrivedMs: Long,
    ) : AlertKey {
        override val tag get() = "${ref.kind}:${ref.id}:$arrivedMs"
    }

    data class Held(
        val fileId: String,
    ) : AlertKey {
        override val tag get() = "HELD:$fileId"
    }

    data class LastCopy(
        val id: String,
        val piece: Int,
    ) : AlertKey {
        override val tag get() = "LAST:$id:$piece"
    }

    data class Problem(
        val kind: ProblemKind,
        val id: Long = 0,
    ) : AlertKey {
        override val tag get() = "$kind:$id"
    }
}
