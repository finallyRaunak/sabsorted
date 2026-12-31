package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.store.AndroidFetchedStore
import com.itoolverse.sabsorted.data.store.FetchedStore
import com.itoolverse.sabsorted.data.store.FetchedTables
import com.itoolverse.sabsorted.data.store.Row
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.rows
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

private const val MAX_FILE_NAME_BYTES = 255
private const val MAX_CALL_BYTES = 400 * 1024L

/** The provider of picture messages over the tables of [android], as far as the writing of one asks it. */
internal class FakeFetchedTables(
    private val android: FakeReceiveTables,
) : FetchedTables {
    /** How many of the next inserts of each kind the store refuses. */
    var refusedMessages = 0
    var refusedParts = 0
    var refusesUpdates = false
    var refusesDeletes = false
    var failsQueriesByTransaction = false
    var failsPartReads = false

    /** Asked before each call of Android's: to fail it, as the provider may, by throwing. */
    var beforeCall: () -> Unit = {}

    override fun messages(
        columns: Array<String>,
        selection: String,
        arguments: List<String>,
    ): List<Row> {
        beforeCall()
        check(!failsQueriesByTransaction || "tr_id=?" !in selection) { "made-up failure" }
        val where = bound(selection)
        return android.query("SELECT ${columns.joinToString()} FROM pdu WHERE $where ORDER BY _id", arguments)
    }

    override fun addresses(mmsId: Long) =
        android.source("addr", "msg_id=$mmsId").rows(arrayOf("_id", "address", "type"), null, "_id", Int.MAX_VALUE) {
            it
        }

    override fun parts(mmsId: Long) =
        android
            .source(
                "part",
                "mid=$mmsId",
            ).rows(arrayOf("_id", "seq", "ct", "text"), null, "seq, _id", Int.MAX_VALUE) {
                it
            }

    @Suppress("ReturnCount") // One for each way of refusing.
    override fun insertMessage(values: Map<String, Any>): Long {
        beforeCall()
        if (refusedMessages > 0) {
            refusedMessages--
            return 0
        }
        if (isTooLarge(values)) return 0
        // The provider marks a row outside the inbox read.
        return android.add("pdu", values + mapOf("read" to 1, "creator" to android.creator))
    }

    override fun insertAddress(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long {
        beforeCall()
        return if (android.refuses || isTooLarge(values)) 0 else android.add("addr", values + ("msg_id" to mmsId))
    }

    @Suppress("ReturnCount") // One for each way of refusing.
    override fun insertPart(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long {
        beforeCall()
        if (refusedParts > 0) {
            refusedParts--
            return 0
        }
        if (isTooLarge(values)) return 0
        if (hasFile(values["ct"] as String)) {
            val last = File(values["cl"] as String? ?: "").name
            val file = "PART_1800000000000" + if (last.isEmpty()) "" else "_$last"
            if (file.toByteArray().size > MAX_FILE_NAME_BYTES || '\u0000' in file) return 0
            // Its file is there already: two parts of one name in the same millisecond.
            val same = android.query("SELECT _id FROM part WHERE mid=$mmsId AND IFNULL(cl,'')=?", listOf(last))
            if (same.any { hasFile(typeOf(it.number("_id")!!)) }) return 0
        }
        return android.add("part", values + ("mid" to mmsId))
    }

    override fun writePart(
        partId: Long,
        data: ByteArray,
    ): Boolean {
        beforeCall()
        return hasFile(typeOf(partId)) && android.change("UPDATE part SET data=? WHERE _id=$partId", listOf(data)) == 1
    }

    private fun typeOf(partId: Long) = android.query("SELECT ct FROM part WHERE _id=$partId").single().text("ct")!!

    // A call to the provider crosses binder, where a large one is refused; its strings go as UTF-16.
    private fun isTooLarge(values: Map<String, Any>) =
        values.values.sumOf { 2L * ((it as? String)?.length ?: 0) } > MAX_CALL_BYTES

    private fun hasFile(type: String) = type != "text/plain" && type != "application/smil"

    override fun openPart(partId: Long): InputStream? =
        if (failsPartReads) {
            null
        } else {
            ByteArrayInputStream(android.bytes("SELECT data FROM part WHERE _id=$partId") ?: ByteArray(0))
        }

    override fun update(
        values: Map<String, Any>,
        selection: String,
        arguments: List<String>,
    ): Int {
        beforeCall()
        if (refusesUpdates || isTooLarge(values)) return 0
        val set = values.keys.joinToString { "$it=?" }
        return android.change("UPDATE pdu SET $set WHERE ${bound(selection)}", values.values.toList() + arguments)
    }

    override fun delete(
        selection: String,
        arguments: List<String>,
    ): Int {
        beforeCall()
        if (refusesDeletes) return 0
        val where = bound(selection)
        val ids = android.query("SELECT _id FROM pdu WHERE $where", arguments).map { it.number("_id")!! }
        ids.forEach {
            android.change("DELETE FROM part WHERE mid=$it")
            android.change("DELETE FROM addr WHERE msg_id=$it")
            android.change("DELETE FROM pdu WHERE _id=$it")
        }
        return ids.size
    }

    override fun threadOf(addresses: Set<String>): Long = android.thread(addresses.sorted().joinToString(" "))

    private fun bound(selection: String) = selection.ifEmpty { "1" }
}

internal fun fakeFetchedStore(
    tables: FakeFetchedTables,
    phone: MadePhone,
): FetchedStore =
    AndroidFetchedStore(
        object : SmsAccess {
            override fun isReady() = phone.ready
        },
        tables,
    )
