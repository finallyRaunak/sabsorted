// Every message of the phone gets its row, so that it can be held where it is and a waiting note can find it.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.sync.Origin
import com.itoolverse.sabsorted.data.sync.WriteResult

internal suspend fun writeMissingRows(
    phone: RestorePhone,
    data: RestoreData,
) {
    MessageKind.entries.forEach { kind ->
        var after = Long.MIN_VALUE
        while (true) {
            val ids =
                phone.store
                    .stubs(kind, after, PAGE)
                    .orSilent()
                    .map { it.ref.id }
            if (ids.isEmpty()) break
            after = ids.last()
            val known = data.databases.requireDerived { it.dao().rowsAt(kind, ids) }.mapTo(HashSet()) { it.providerId }
            val missing = ids.filterNot(known::contains).map { MessageRef(kind, it) }
            if (missing.isNotEmpty()) write(phone, data, missing)
        }
    }
}

private suspend fun write(
    phone: RestorePhone,
    data: RestoreData,
    missing: List<MessageRef>,
) {
    val written = data.writer.write(phone.store.read(missing).orSilent(), Origin.REBUILD)
    val isWritten = written == WriteResult.WRITTEN || written == WriteResult.UNARCHIVE_PENDING
    if (!isWritten) throw Halt(RestoreProblem.DATA_UNAVAILABLE)
}
