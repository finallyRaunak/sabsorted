package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.data.user.BackupFileRow
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class FakeFile(
    var name: String,
    var bytes: ByteArray = ByteArray(0),
    var isPublished: Boolean = false,
)

/** A folder in memory, which outlives the process. [step] is told before and after everything done with it. */
class FakeFolder : BackupPlaces {
    val files = LinkedHashMap<String, FakeFile>()
    var isThere = true
    var free: Long? = 10L * 1024 * 1024 * 1024

    /** Android 8 and 9 before the person allowed storage. */
    var isNotAllowed = false

    override fun needsPermission() = isNotAllowed

    /** Bytes taken before a write fails, as on a full disk. */
    var roomLeft = Int.MAX_VALUE
    var full: () -> IOException = { IOException("made-up full disk") }

    /** Opening throws this, as a folder whose right was taken back. */
    var denied: (() -> Exception)? = null

    /** The name a file gets as it is published, when Android changes it then. */

    var renamedOnPublish: ((String) -> String)? = null
    var step: (String) -> Unit = {}

    /** There, and left out of what the folder lists, as by a provider that is still loading. */
    var unlisted = setOf<String>()

    /** Opening these says "not found", and these say nothing. */
    var notFound = setOf<String>()
    var silent = setOf<String>()

    /** Opening these fails for a reason that is not "not found". */
    var failing = setOf<String>()
    var isSizeTold = true
    private var made = 0

    private fun <T> at(
        name: String,
        work: () -> T,
    ): T {
        step("before $name")
        val result = work()
        step("after $name")
        return result
    }

    override fun isReady() = at("ready") { isThere }

    override fun create(name: String) =
        at("create") {
            if (!isThere) return@at null
            // As Android: a name that is taken is changed.
            val given = if (files.values.any { it.name == name }) "$name (1)" else name
            val uri = "fake:${++made}"
            files[uri] = FakeFile(given)
            PlacedFile(uri, given)
        }

    override fun write(uri: String): OutputStream {
        val file = checkNotNull(files[uri])
        return object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))

            override fun write(
                b: ByteArray,
                off: Int,
                len: Int,
            ) = at("write") {
                if (len > roomLeft) throw full()
                roomLeft -= len
                file.bytes += b.copyOfRange(off, off + len)
            }

            override fun close() = at("close") {}
        }
    }

    override fun open(uri: String): InputStream? =
        at("open") {
            denied?.let { throw it() }
            if (uri in failing) throw IOException("made-up")
            if (uri in notFound || (isThere && uri !in files)) throw FileNotFoundException("made-up")
            files[uri]?.takeIf { isThere && uri !in silent }?.let { told(it.bytes) }
        }

    // The step "end of file" is a whole read that is done: a header alone never comes to it.
    private fun told(bytes: ByteArray) =
        object : ByteArrayInputStream(bytes) {
            private var isTold = false

            override fun read(
                b: ByteArray,
                off: Int,
                len: Int,
            ) = super.read(b, off, len).also {
                if (it < 0 && !isTold) {
                    isTold = true
                    step("end of file")
                }
            }
        }

    override fun publish(file: PlacedFile) =
        at("publish") {
            files[file.uri]?.let { found ->
                found.isPublished = true
                renamedOnPublish?.let { found.name = it(found.name) }
                PlacedFile(file.uri, found.name)
            }
        }

    override fun remove(record: BackupFileRow) =
        at("remove") {
            val uri = record.uri
            if (!isThere) return@at false
            if (uri != null) {
                if (files[uri]?.name == record.name) files.remove(uri)
            } else {
                files.entries.removeAll { it.value.name == record.name && it.value.bytes.isEmpty() }
            }
            true
        }

    override fun find() =
        at("find") {
            val found = files.map { (uri, file) -> FoundFile(uri, file.name, isPending = !file.isPublished) }
            FoundFiles(found, !isThere)
        }

    override fun isGone(record: BackupFileRow) =
        at("gone") {
            isThere && denied == null &&
                (record.uri !in files || record.uri in unlisted)
        }

    override fun sizeOf(uri: String) =
        files[uri]
            ?.bytes
            ?.size
            ?.toLong()
            ?.takeIf { isSizeTold }

    override fun freeBytes() = free

    override fun useFolder(tree: String) = true
}
