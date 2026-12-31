// The messages the summary stands for, by their alert tags, so that one told again is not counted twice.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.File

/**
 * [isTold]: a summary that counts it was listed. [isLoud]: the summary is still to sound for it. [wasShown]:
 * its own alert was listed. [toldAs]: the [Posting.heard] of the summary that told of it.
 */
data class Counted(
    val tag: String,
    val listDateMs: Long,
    val isTold: Boolean,
    val isLoud: Boolean = false,
    val wasShown: Boolean = false,
    val toldAs: Long = 0,
)

data class SummaryState(
    val counted: List<Counted> = emptyList(),
)

/** Nothing here throws. */
interface SummaryFile {
    /** Empty when there is no file or it cannot be read. */
    fun read(): SummaryState

    fun write(state: SummaryState): Boolean
}

private const val VERSION = "1"
private const val FIELDS = 6

class StoredSummaryFile(
    private val path: File,
    private val files: SafeFiles = SafeFiles(),
) : SummaryFile {
    override fun read(): SummaryState =
        runCatching {
            val lines = path.readText().split('\n')
            require(lines.first() == VERSION)
            SummaryState(
                lines.drop(1).map { line ->
                    val fields = line.split(' ')
                    require(fields.size == FIELDS)
                    val (isTold, isLoud, wasShown) = fields.subList(2, FIELDS - 1).map { it.toBooleanStrict() }
                    Counted(fields[0], fields[1].toLong(), isTold, isLoud, wasShown, fields.last().toLong())
                },
            )
        }.getOrDefault(SummaryState())

    override fun write(state: SummaryState): Boolean =
        runCatching {
            val lines =
                listOf(VERSION) +
                    state.counted.map {
                        "${it.tag} ${it.listDateMs} ${it.isTold} ${it.isLoud} ${it.wasShown} ${it.toldAs}"
                    }
            files.replace(path, lines.joinToString("\n"))
        }.isSuccess
}
