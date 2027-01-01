// The one watcher: every place outside its own records that the app puts something, searched for the marks.

package com.itoolverse.sabsorted.privacy

import androidx.work.OneTimeWorkRequest
import org.junit.Assert.assertEquals
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream

private const val MOST_POINTS = 400
private const val FRAMES = 6
private const val SEEN = 40

/**
 * Collects each place a mark was found, and each error that went where none was expected; at the end of a test
 * there may be none. It reads standard output and error, takes over what nothing caught, and after every path
 * reads all files and asks each [always] of the test again.
 */
internal class Watch : TestRule {
    private val found = mutableSetOf<String>()
    private val probes = mutableListOf<(String) -> Unit>()
    private var trip: Trip? = null

    // What was in the folder of all files before this test: of other tests of this process, and left as it is.
    private var others = emptySet<File>()

    override fun apply(
        base: Statement,
        description: Description,
    ): Statement =
        object : Statement() {
            override fun evaluate() {
                val written = ByteArrayOutputStream()
                val out = System.out
                val err = System.err
                val handler = Thread.getDefaultUncaughtExceptionHandler()
                System.setOut(PrintStream(written, true))
                System.setErr(PrintStream(written, true))
                Thread.setDefaultUncaughtExceptionHandler { _, error -> uncaught(error) }
                others = watchedFolder().listFiles().orEmpty().toSet()
                try {
                    base.evaluate()
                } finally {
                    System.setOut(out)
                    System.setErr(err)
                    Thread.setDefaultUncaughtExceptionHandler(handler)
                }
                look("standard output and error", written.toString())
                disk("left behind")
                assertEquals("marks found", "", found.joinToString("\n"))
            }
        }

    fun look(
        surface: String,
        value: Any?,
        allowed: Set<Mark> = emptySet(),
    ) {
        val marks = marksIn(value.toString()) - allowed
        if (marks.isNotEmpty()) found += "$surface holds $marks: ${around(value.toString(), marks)}"
    }

    private fun around(
        value: String,
        marks: Set<Mark>,
    ): String {
        val pieces = marks.first().pieces
        val at = pieces.map { value.indexOf(it, ignoreCase = true) }.firstOrNull { it >= 0 } ?: 0
        return value.drop((at - SEEN).coerceAtLeast(0)).take(SEEN * 2).replace('\n', ' ')
    }

    /**
     * [run] once with each call that can fail failing, the kinds of error in turn, and once with none. At least
     * [atLeast] failures have to be reached: a path that stops early reaches fewer.
     */
    fun sweep(
        atLeast: Int,
        run: (Trip) -> Unit,
    ) {
        var at = 0
        do {
            val next = Trip(at, FAULTS[at % FAULTS.size])
            trip = next
            probes.clear()
            run(next)
            check(++at < MOST_POINTS) { "a path without an end" }
        } while (next.isHit)
        trip = null
        probes.clear()
        check(at - 1 >= atLeast) { "only ${at - 1} of $atLeast forced failures were reached" }
    }

    /** [probe] is run after every path of this run, with its name: what a phone has outside its files. */
    fun always(probe: (String) -> Unit) {
        probes += probe
    }

    /**
     * Runs [work]. An error that leaves it fails the test, unless it is a forced one and [mayPass], or of the class
     * [named]. What any error says is searched.
     */
    fun leaving(
        path: String,
        mayPass: Boolean = false,
        named: Class<out Throwable>? = null,
        work: () -> Unit,
    ) {
        look("path", path)
        runCatching(work).onFailure {
            look("error leaving: $path", saidByApp(it))
            val isExpected = (mayPass && isForced(it)) || named?.isInstance(it) == true
            if (!isExpected) found += "error left $path: ${whereOf(it)}"
        }
        after(path)
    }

    /** What the probes and the files hold now, with no call failing meanwhile. */
    fun after(path: String) {
        val armed = trip?.isArmed
        trip?.isArmed = false
        probes.forEach { it(path) }
        disk(path)
        armed?.let { trip?.isArmed = it }
    }

    private fun uncaught(error: Throwable) {
        look("uncaught", saidByApp(error))
        if (!isForced(error)) found += "uncaught, and not forced: ${whereOf(error)}"
        ownEnd("uncaught", error)
    }

    // The kind of the error and the lines it passed, which a failure can be found by.
    private fun whereOf(error: Throwable): String {
        val lines = error.stackTrace.filter { it.className.startsWith("com.itoolverse.") }.take(FRAMES)
        return "${error.javaClass.simpleName} at ${lines.joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }}"
    }

    fun work(
        path: String,
        name: String,
        request: OneTimeWorkRequest?,
    ) {
        look("work name: $path", name)
        if (request == null) return
        look("work tag: $path", request.tags.joinToString())
        request.workSpec.input.keyValueMap.forEach { (key, value) ->
            look("work input: $path", "$key=${flat(value)}")
        }
    }

    private fun flat(value: Any?): String =
        when (value) {
            is ByteArray -> readable(value)
            is Array<*> -> value.joinToString { flat(it) }
            is IntArray -> value.joinToString()
            is LongArray -> value.joinToString()
            else -> value.toString()
        }

    /** Every name under the folder of all files, and what each file holds that may not hold it. */
    fun disk(path: String) {
        val folder = watchedFolder()
        folder.walkTopDown().onEnter { it !in others }.filter { it != folder && it !in others }.forEach { file ->
            val name = file.relativeTo(folder).invariantSeparatorsPath
            look("file name: $path", name)
            if (file.isFile && !isLibrary(file)) {
                val allowed = mayHold(name)
                if (allowed != EVERY_MARK) {
                    val bytes = runCatching { file.readBytes() }.getOrDefault(ByteArray(0))
                    look("file: $path: $name", readable(bytes), allowed)
                }
            }
        }
    }

    private fun isLibrary(file: File) = file.extension in setOf("dylib", "so", "dll")
}
