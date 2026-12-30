package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.alert.AlertContent

/** Where a received message is now. */
sealed interface Kept {
    class Row(
        val ref: MessageRef,
    ) : Kept

    class InFile(
        val id: String,
    ) : Kept

    /** Neither took it: its alert is the last copy. */
    data object Nowhere : Kept
}

/**
 * What an alert is made from, once a message has been saved, held or given up. [arrivedAtMs] of a saved one is
 * the date of its row. [body] is null for a picture message and for one that cannot be read.
 */
@Suppress("LongParameterList") // What an alert is made from.
class SavedMessage(
    val kept: Kept,
    val sender: String?,
    val body: String?,
    val subId: Int?,
    val arrivedAtMs: Long,
    val sentAtMs: Long?,
    val content: AlertContent,
) {
    override fun toString() = "SavedMessage($content, content hidden)"
}
