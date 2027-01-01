package com.itoolverse.sabsorted.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

private val WRITES_OUT =
    Regex(
        listOf(
            """\bLog\.""",
            """android\.util\.Log\b""",
            """\bprint(ln)?\s*\(""",
            "printStackTrace",
            """System\.(out|err)\b""",
            """\bTimber\b""",
            """java\.util\.logging""",
            """\bLogger\b""",
        ).joinToString("|"),
    )

/** The app writes nothing to the log or to standard output, so no message can reach them from a line of ours. */
class NoLoggingTest {
    // The working folder of a unit test is the module's.
    private val sources =
        listOf("src/main", "../parser/src/main")
            .flatMap { File(it).walkTopDown().filter { file -> file.extension in setOf("kt", "java") }.toList() }

    @Test
    fun `no line of the app or of the parser writes to a log`() {
        val lines =
            sources.flatMap { file ->
                file.readLines().mapIndexedNotNull { at, line ->
                    "${file.path}:${at + 1}: $line".takeIf { WRITES_OUT.containsMatchIn(line) }
                }
            }

        assertEquals("", lines.joinToString("\n"))
    }

    @Test
    fun `the scan reads both modules and knows the ways of writing`() {
        assertTrue(sources.any { it.name == "Sender.kt" })
        assertTrue(sources.any { it.name == "MessageSorter.kt" })
        listOf(
            "Log.d(TAG, body)",
            "import android.util.Log",
            "println(sms)",
            "print (sms)",
            "error.printStackTrace()",
            "System.err.write(bytes)",
            "Timber.d(body)",
            "import java.util.logging.Level",
            "Logger.getLogger(TAG).info(body)",
        ).forEach { assertTrue(it, WRITES_OUT.containsMatchIn(it)) }
    }
}
