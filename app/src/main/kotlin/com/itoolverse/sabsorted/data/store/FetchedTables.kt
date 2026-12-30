// What writing a fetched picture message asks of Android's provider, apart so that the rest is tested on the JVM.

package com.itoolverse.sabsorted.data.store

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import androidx.core.net.toUri
import java.io.InputStream

/** Each call may throw. A selection holds numbers alone; text is passed beside it, in [arguments]. */
@Suppress("TooManyFunctions") // One for each thing asked of the provider.
internal interface FetchedTables {
    /** The table of picture messages. */
    fun messages(
        columns: Array<String>,
        selection: String,
        arguments: List<String> = emptyList(),
    ): List<Row>

    fun addresses(mmsId: Long): List<Row>

    fun parts(mmsId: Long): List<Row>

    /** The new id, or 0 when the store refused the row. */
    fun insertMessage(values: Map<String, Any>): Long

    fun insertAddress(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long

    fun insertPart(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long

    fun writePart(
        partId: Long,
        data: ByteArray,
    ): Boolean

    fun openPart(partId: Long): InputStream?

    fun update(
        values: Map<String, Any>,
        selection: String,
        arguments: List<String>,
    ): Int

    fun delete(
        selection: String,
        arguments: List<String>,
    ): Int

    fun threadOf(addresses: Set<String>): Long?
}

/** The collection address alone for updates and deletes, so that the selection counts. */
@Suppress("TooManyFunctions") // As the interface, and what serves it.
internal class AndroidFetchedTables(
    context: Context,
) : FetchedTables {
    private val context = context.applicationContext
    private val resolver = this.context.contentResolver

    override fun messages(
        columns: Array<String>,
        selection: String,
        arguments: List<String>,
    ): List<Row> = read(MMS_URI, columns, selection, arguments)

    override fun addresses(mmsId: Long): List<Row> =
        read("content://mms/$mmsId/addr".toUri(), arrayOf("_id", "address", "type"), null, emptyList())

    override fun parts(mmsId: Long): List<Row> =
        read("content://mms/$mmsId/part".toUri(), arrayOf("_id", "seq", "ct", "text"), null, emptyList())

    override fun insertMessage(values: Map<String, Any>): Long = insert(MMS_URI, values)

    override fun insertAddress(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long = insert("content://mms/$mmsId/addr".toUri(), values)

    override fun insertPart(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long = insert("content://mms/$mmsId/part".toUri(), values)

    override fun writePart(
        partId: Long,
        data: ByteArray,
    ): Boolean = resolver.openOutputStream(partUri(partId))?.use { it.write(data) } != null

    override fun openPart(partId: Long): InputStream? = resolver.openInputStream(partUri(partId))

    override fun update(
        values: Map<String, Any>,
        selection: String,
        arguments: List<String>,
    ): Int = resolver.update(MMS_URI, content(values), selection, arguments.toTypedArray())

    override fun delete(
        selection: String,
        arguments: List<String>,
    ): Int = resolver.delete(MMS_URI, selection, arguments.toTypedArray())

    override fun threadOf(addresses: Set<String>): Long = Telephony.Threads.getOrCreateThreadId(context, addresses)

    private fun partUri(id: Long) = "content://mms/part/$id".toUri()

    private fun read(
        uri: Uri,
        columns: Array<String>,
        selection: String?,
        arguments: List<String>,
    ): List<Row> {
        val cursor =
            resolver.query(uri, columns, selection, arguments.toTypedArray().takeIf { it.isNotEmpty() }, "_id")
                ?: throw NoCursorException()
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    val values =
                        columns.associateWith { column ->
                            val text = it.getString(it.getColumnIndexOrThrow(column))
                            text to text?.toLongOrNull()
                        }
                    add(KeptRow(values))
                }
            }
        }
    }

    // A refused insert answers with no address, or one that ends in 0.
    private fun insert(
        uri: Uri,
        values: Map<String, Any>,
    ): Long = resolver.insert(uri, content(values))?.lastPathSegment?.toLongOrNull() ?: 0

    private fun content(values: Map<String, Any>) =
        ContentValues().apply {
            values.forEach { (column, value) ->
                when (value) {
                    is Int -> put(column, value)
                    is Long -> put(column, value)
                    else -> put(column, value.toString())
                }
            }
        }
}
