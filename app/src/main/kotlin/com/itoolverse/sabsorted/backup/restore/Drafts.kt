// Our own half written drafts, found by the transaction id we gave them and by nothing else.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.data.store.AddingStore
import com.itoolverse.sabsorted.data.store.StoreAnswer

/**
 * Removes every draft with [trId]. True only when the store said which rows there are and no draft is left, so
 * that the id may be forgotten. A message that reached its box is whole, and stays.
 */
internal fun AddingStore.removeDraft(trId: String): Boolean {
    val rows = (rowsWith(trId) as? StoreAnswer.Rows)?.value ?: return false
    // Each is tried, also after one that stayed.
    return rows.filter { it.isDraft }.map { deleteDraft(it.id, trId) }.all { it }
}
