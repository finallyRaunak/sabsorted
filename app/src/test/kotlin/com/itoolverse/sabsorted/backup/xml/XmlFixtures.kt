package com.itoolverse.sabsorted.backup.xml

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.ReadEnd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import java.io.File
import java.util.Base64

internal const val HEADER = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n"

internal fun smses(vararg elements: String) =
    HEADER + "<smses count=\"${elements.size}\">\n" + elements.joinToString("\n") + "\n</smses>\n"

internal fun sms(
    body: String = "Hello",
    address: String = "+915550000001",
    extra: String = "date=\"1798455600123\" type=\"1\" read=\"1\"",
) = "<sms address=\"$address\" body=\"$body\" $extra />"

internal fun mms(
    parts: String,
    addresses: String = addr("+915550000002", 137) + addr("insert-address-token", 151),
    extra: String = "date=\"1798455660000\" msg_box=\"1\" read=\"0\" m_type=\"132\"",
) = "<mms $extra><parts>$parts</parts><addrs>$addresses</addrs></mms>"

internal fun textPart(text: String) = "<part seq=\"0\" ct=\"text/plain\" cl=\"null\" text=\"$text\" />"

internal fun dataPart(
    data: String,
    name: String = "a.jpg",
) = "<part seq=\"0\" ct=\"image/jpeg\" cl=\"$name\" text=\"null\" data=\"$data\" />"

internal fun addr(
    address: String,
    type: Int,
) = "<addr address=\"$address\" type=\"$type\" charset=\"106\" />"

internal fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

internal fun bytes(size: Int) = ByteArray(size) { (it * 31 + it / 251).toByte() }

internal class Read(
    val records: List<BackupRecord>,
    val end: ReadEnd,
) {
    val sms get() = records.filterIsInstance<BackupRecord.Sms>()
    val mms get() = records.filterIsInstance<BackupRecord.Mms>()
    val skipped get() = (end as? ReadEnd.Complete)?.skipped ?: (end as ReadEnd.Damaged).skipped

    fun content(
        n: Int,
        part: Int,
    ): ByteArray =
        records
            .filterIsInstance<BackupRecord.Chunk>()
            .filter { it.n == n && it.part == part }
            .fold(ByteArray(0)) { all, chunk -> all + chunk.bytes }
}

internal fun XmlSource.readAll(): Read {
    val records = mutableListOf<BackupRecord>()
    val end = runBlocking { each { records += it } }
    return Read(records, end)
}

internal fun read(
    xml: String,
    scratch: File,
    limits: XmlLimits = XmlLimits(),
) = XmlSource({ xml.byteInputStream() }, scratch, limits).readAll()

internal fun assertRefused(
    problem: FileProblem,
    xml: String,
    scratch: File,
    limits: XmlLimits = XmlLimits(),
) {
    val thrown = assertThrows(BackupFileException::class.java) { read(xml, scratch, limits) }
    assertEquals(problem, thrown.problem)
    assertEquals(problem.name, thrown.message)
    assertEquals(null, thrown.cause)
}
