package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.messaging.alert.AlertMark

/** What derived.db says of a message, as far as an alert goes. */
data class SortedAs(
    val isSpam: Boolean = false,
    /** In Spam by a word rule of the person. */
    val isWordSpam: Boolean = false,
    val isScam: Boolean = false,
    val isCode: Boolean = false,
) {
    /**
     * RULE-43 and RULE-60. A message with a code is never marked. One that was moved says so before anything
     * else, as it is gone from the inbox.
     */
    val mark
        get() =
            when {
                isCode -> AlertMark.NONE
                isWordSpam -> AlertMark.MOVED_TO_SPAM
                isScam -> AlertMark.POSSIBLE_SCAM
                else -> AlertMark.NONE
            }
}
