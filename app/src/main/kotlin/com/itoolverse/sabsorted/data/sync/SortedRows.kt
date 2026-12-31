package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.model.MessageRef

/**
 * Told which messages were just sorted and written, those of an import left out. It returns at once: a writer
 * waits for it.
 */
fun interface SortedRows {
    fun sorted(
        refs: List<MessageRef>,
        isRebuild: Boolean,
    )
}
