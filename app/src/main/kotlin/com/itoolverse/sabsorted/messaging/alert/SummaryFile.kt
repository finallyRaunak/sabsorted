// The messages the summary stands for, by their alert tags, so that one told again is not counted twice.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.File

/**
 * [isMarked]: the message was noted as alerted once a listed summary counted it. [hasSounded]: it was heard, by
 * its own alert or the summary's.
 */
data class Counted(
    val tag: String,
    val listDateMs: Long,
    val isMarked: Boolean,
    val hasSounded: Boolean = false,
)

/** [wasListed]: Android has shown the summary. If it is then gone, the person cleared it. */
data class SummaryState(
    val wasListed: Boolean = false,
    val counted: List<Counted> = emptyList(),
)

/** Nothing here throws. */
interface SummaryFile {
    /** Empty when there is no file or it cannot be read. */
    fun read(): SummaryState

    fun write(state: SummaryState): Boolean
}

private const val VERSION = "1"
private const val FIELDS = 4

class StoredSummaryFile(
    private val path: File,
    private val files: SafeFiles = SafeFiles(),
) : SummaryFile {
    override fun read(): SummaryState =
        runCatching {
            val lines = path.readText().split('\n')
            require(lines.first() == VERSION)
            SummaryState(
                wasListed = lines[1].toBooleanStrict(),
                counted =
                    lines.drop(2).map { line ->
                        val fields = line.split(' ')
                        require(fields.size == FIELDS)
                        val (isMarked, hasSounded) = fields.drop(2).map { it.toBooleanStrict() }
                        Counted(fields[0], fields[1].toLong(), isMarked, hasSounded)
                    },
            )
        }.getOrDefault(SummaryState())

    override fun write(state: SummaryState): Boolean =
        runCatching {
            val lines =
                listOf(VERSION, state.wasListed.toString()) +
                    state.counted.map { "${it.tag} ${it.listDateMs} ${it.isMarked} ${it.hasSounded}" }
            files.replace(path, lines.joinToString("\n"))
        }.isSuccess
}
