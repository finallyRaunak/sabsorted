package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.store.FoundRow
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.receive.HeldMessage
import com.itoolverse.sabsorted.messaging.receive.HeldNotices
import com.itoolverse.sabsorted.messaging.receive.ReadNotice

/** Notices and their rows in memory. A notice is known by its bytes, SIM and arrival time. */
class FakeHeldNotices : HeldNotices {
    class Stored(
        val id: Long,
        val bytes: String,
        val subId: Int?,
        val dateMs: Long,
        var isSeen: Boolean = false,
    )

    val rows = mutableListOf<Stored>()
    val calls = mutableListOf<String>()
    var isReadable = true
    var refuses = false

    override fun read(notice: HeldMessage.Notice): ReadNotice? {
        calls.add("read")
        return ReadNotice("+91 00000 54321").takeIf { isReadable }
    }

    override fun find(notice: HeldMessage.Notice): StoreAnswer<List<FoundRow>> {
        calls.add("find")
        val found =
            rows.filter {
                it.bytes == String(notice.bytes) && it.subId == notice.subId && it.dateMs == stored(notice)
            }
        return StoreAnswer.Rows(found.map { FoundRow(it.id, it.dateMs, it.isSeen) })
    }

    override fun insert(notice: HeldMessage.Notice): Long {
        calls.add("insert")
        if (refuses) return 0
        val id = rows.size + 1L
        rows.add(Stored(id, String(notice.bytes), notice.subId, stored(notice)))
        return id
    }

    override fun setSeen(
        id: Long,
        dateMs: Long,
    ): Boolean {
        val row = rows.firstOrNull { it.id == id && it.dateMs == dateMs } ?: return false
        row.isSeen = true
        return true
    }

    private fun stored(notice: HeldMessage.Notice) = notice.arrivedAtMs / 1_000 * 1_000
}
