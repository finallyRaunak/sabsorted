// What a decision tells whoever keeps a copy of it outside the databases.

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.user.SenderList

/** A decision that changes who is heard. Those about single messages, pins and new word rules change nothing. */
sealed interface DecisionChange {
    class OnList(
        val senderKey: String,
        val list: SenderList,
        val listed: Boolean,
    ) : DecisionChange {
        override fun toString() = "OnList($list, $listed)"
    }

    class GroupMuted(
        val chatKey: String,
        val muted: Boolean,
    ) : DecisionChange {
        override fun toString() = "GroupMuted($muted)"
    }

    data object MarkedSpam : DecisionChange

    data object NotSpam : DecisionChange

    /** [senderKey] is null for a word rule. */
    class SpamRuleRemoved(
        val senderKey: String?,
    ) : DecisionChange {
        override fun toString() = "SpamRuleRemoved"
    }

    /** Whatever an undo takes back. */
    data object Undone : DecisionChange
}

fun interface DecisionHook {
    /**
     * Runs [write], which saves the decision in user.db and says whether it did, and gives its answer. False
     * without running it when the decision must not be saved now. What [write] throws is thrown on. It is called
     * with no lock of the data layer held, and [write] must not call it again.
     */
    suspend fun around(
        change: DecisionChange,
        write: suspend () -> Boolean,
    ): Boolean
}
