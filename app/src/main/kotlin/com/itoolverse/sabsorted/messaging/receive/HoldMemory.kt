package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef

/** What this process remembers from one try to the next. */
class HoldMemory {
    internal class Row(
        val ref: MessageRef,
        val dateMs: Long,
        /** Its alert showed while it was still held. */
        val wasAlerted: Boolean = false,
    )

    /** Files that count as tried although that could not be written in them. */
    internal val tried = HashSet<String>()

    /**
     * The row each file is in the store as, kept also once the file is gone: one row answers for one file
     * only, and a file that has a row is never inserted again.
     */
    internal val rows = HashMap<String, Row>()

    /** Files whose alert has been moved to their row. */
    internal val moved = HashSet<String>()

    internal fun isOfAnother(
        ref: MessageRef,
        id: String,
    ) = rows.any { it.key != id && it.value.ref == ref }

    companion object {
        /** The one for every try of this process. */
        val process = HoldMemory()
    }
}
