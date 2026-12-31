// Made-up marks that are driven through the app, and every place outside its own records that they are searched in.

package com.itoolverse.sabsorted.privacy

import androidx.sqlite.SQLiteException
import androidx.work.OneTimeWorkRequest
import com.itoolverse.sabsorted.messaging.alert.AlertFacts
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertPrivacy
import com.itoolverse.sabsorted.messaging.alert.AlertTexts
import com.itoolverse.sabsorted.messaging.alert.CheckedPoster
import com.itoolverse.sabsorted.messaging.alert.KeyedChatGroups
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.alert.ShownAlerts
import com.itoolverse.sabsorted.messaging.alert.StoredSummaryFile
import com.itoolverse.sabsorted.messaging.fake.FakeAlertClock
import com.itoolverse.sabsorted.messaging.fake.FakeAlertWords
import com.itoolverse.sabsorted.messaging.fake.FakeLife
import com.itoolverse.sabsorted.messaging.fake.FakeSeenMarks
import com.itoolverse.sabsorted.messaging.fake.FakeShownAlerts
import com.itoolverse.sabsorted.messaging.fake.ManualExecutor
import com.itoolverse.sabsorted.messaging.hand.EndRecordFile
import com.itoolverse.sabsorted.messaging.hand.InHand
import com.itoolverse.sabsorted.messaging.hand.OwnEnd
import org.junit.Assert.assertEquals
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import java.util.Base64

internal const val MARK_NUMBER = "+910000098765"
internal const val MARK_NAME = "Zqxname Made-up"
internal const val MARK_CODE = "739184"
internal const val MARK_TEXT = "zqxwords made-up"
internal const val MARK_OTP = "$MARK_CODE is your OTP for $MARK_TEXT"
internal const val MARK_ALL = "$MARK_TEXT $MARK_NUMBER $MARK_NAME $MARK_CODE"

/** What is searched for. The number also without its country code, and as people write it. */
internal enum class Mark(
    vararg val needles: String,
) {
    TEXT("zqxwords"),
    NUMBER("0000098765", "00000 98765"),
    NAME("zqxname"),
    CODE(MARK_CODE),
}

internal val EVERY_MARK = Mark.entries.toSet()

internal fun marksIn(value: String): Set<Mark> =
    Mark.entries.filterTo(mutableSetOf()) { mark -> mark.needles.any { value.contains(it, ignoreCase = true) } }

// Text as it is written here: a byte to a character, or two, which may begin on either byte.
private fun views(bytes: ByteArray) =
    String(bytes, Charsets.UTF_8) + String(bytes, Charsets.UTF_16BE) +
        String(bytes, 1.coerceAtMost(bytes.size), (bytes.size - 1).coerceAtLeast(0), Charsets.UTF_16BE)

/** [bytes] as each way of writing reads them, and what is in base 64, as a held file is, once more decoded. */
internal fun readable(bytes: ByteArray): String =
    views(bytes) +
        String(bytes, Charsets.UTF_8)
            .lineSequence()
            .filter { BASE_64.matches(it) }
            .joinToString("\n") { line -> runCatching { views(Base64.getDecoder().decode(line)) }.getOrDefault("") }

/** An error as Android may throw one: what it says quotes the message. */
internal val FAULTS: List<() -> Throwable> =
    listOf(
        { SQLiteException(MARK_ALL) },
        { IOException(MARK_ALL) },
    )

private const val MOST_POINTS = 400
private const val FRAMES = 6
private val BASE_64 = Regex("[A-Za-z0-9+/]{8,}={0,2}")

/** Fails the [at]th call that [step] is told of, counted from 0, and no other. */
internal class Trip(
    private val at: Int,
    private val fault: () -> Throwable,
) {
    private var count = 0
    var isArmed = true
    var isHit = false
        private set

    /**
     * Counts from 0 again, so that each part of a long path has a call that fails in the same run: far fewer runs,
     * each with several failures.
     */
    fun nextPart() {
        count = 0
    }

    fun step() {
        if (isArmed && count++ == at) {
            isHit = true
            throw fault()
        }
    }
}

/**
 * Whether the call that is about to fail is one of [methods] in [file]: a made-up part that throws where the app's
 * own never does, as that catches all that Android or a disk throws (see AdapterPrivacyTest).
 */
internal fun isStandInFor(
    file: String,
    methods: Set<String>,
): Boolean = Throwable().stackTrace.any { it.fileName == file && it.methodName in methods }

/** [run] once with each call that can fail failing, the kinds of error in turn, and once with none. */
internal fun sweep(run: (Trip) -> Unit) {
    var at = 0
    do {
        val trip = Trip(at, FAULTS[at % FAULTS.size])
        run(trip)
        check(++at < MOST_POINTS) { "a path without an end" }
    } while (trip.isHit)
}

/**
 * Collects each place a mark was found. As a rule it also reads standard output and error and takes over what
 * nothing caught, and at the end of a test nothing may have been found.
 */
internal class Watch : TestRule {
    private val found = mutableSetOf<String>()

    /** The names of the paths that ran, so that a test can tell that it did what it meant to. */
    val surfaces = mutableMapOf<String, Int>()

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
                Thread.setDefaultUncaughtExceptionHandler { _, error -> ownEnd("uncaught", error) }
                try {
                    base.evaluate()
                } finally {
                    System.setOut(out)
                    System.setErr(err)
                    Thread.setDefaultUncaughtExceptionHandler(handler)
                }
                look("standard output and error", written.toString())
                assertClean()
            }
        }

    fun assertClean() = assertEquals("marks found", "", found.joinToString("\n"))

    fun finds(): List<String> = found.toList().also { found.clear() }

    fun look(
        surface: String,
        value: Any?,
        allowed: Set<Mark> = emptySet(),
    ) {
        val kind = surface.substringBefore(':')
        surfaces[kind] = (surfaces[kind] ?: 0) + 1
        val marks = marksIn(value.toString()) - allowed
        if (marks.isNotEmpty()) found += "$surface holds $marks"
    }

    /** What leaves [path], with all that caused it. */
    fun leaving(
        path: String,
        work: () -> Unit,
    ) {
        look("path", path)
        runCatching(work).onFailure { look("error leaving: $path: ${whereOf(it)}", it.stackTraceToString()) }
    }

    // The kind of the error and the lines of the app it passed, which a failure can be found by.
    private fun whereOf(error: Throwable): String {
        val lines =
            error.stackTrace
                .filter { it.className.startsWith("com.itoolverse.sabsorted.") && ".privacy." !in it.className }
                .filterNot { ".fake." in it.className || "World" in it.className }
                .take(FRAMES)
        return "${error.javaClass.simpleName} at ${lines.joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }}"
    }

    /** An error that reaches the handler for what nothing caught: what that leaves behind. */
    fun ownEnd(
        path: String,
        error: Throwable,
    ) {
        val folder = Files.createTempDirectory("ends").toFile()
        val record = EndRecordFile(folder).also { it.prepare() }
        OwnEnd(InHand(), record, { 1L }, {}, 1, { 1L }, { 1 }, waitMs = 0)
            .uncaughtException(Thread.currentThread(), error)
        files("end record: $path", folder) { emptySet() }
        folder.deleteRecursively()
    }

    fun work(
        path: String,
        name: String,
        request: OneTimeWorkRequest?,
    ) {
        look("work name: $path", name)
        if (request == null) return
        look("work tag: $path", request.tags)
        look("work input: $path", request.workSpec.input.keyValueMap)
    }

    /**
     * Each name under [folder], and what each file holds. [allowed] says which marks a file, named by its path in
     * the folder, may hold.
     */
    fun files(
        path: String,
        folder: File,
        allowed: (String) -> Set<Mark>,
    ) {
        folder.walkTopDown().filter { it != folder }.forEach { file ->
            val name = file.relativeTo(folder).path
            look("file name: $path", name)
            if (file.isFile) {
                look("file: $path: $name", readable(file.readBytes()), allowed(name))
            }
        }
    }

    /**
     * Each of [alerts], and a "not sent" alert for each of [chats], posted by the app's own poster: tags, group
     * names, what a tap says of itself and the files the poster keeps. The notification itself may hold all.
     */
    fun alerts(
        path: String,
        alerts: List<NewAlert>,
        chats: List<String> = emptyList(),
        problems: List<AlertKey.Problem> = emptyList(),
    ) {
        if (alerts.isEmpty() && chats.isEmpty() && problems.isEmpty()) return
        val folder = Files.createTempDirectory("alerts").toFile()
        val clock = FakeAlertClock()
        val android = FakeShownAlerts(clock, FakeLife(), 50)
        val posted = mutableListOf<Posting>()
        val port =
            object : ShownAlerts by android {
                override fun post(posting: Posting) {
                    posted += posting
                    android.post(posting)
                }
            }
        val executor = ManualExecutor()
        val groups = KeyedChatGroups(File(folder, "chat_group_key"), later = { it.run() })
        val summary = StoredSummaryFile(File(folder, "alert_summary"))
        val poster = CheckedPoster(port, FakeSeenMarks(), summary, groups, clock, executor, 50)
        alerts.forEach {
            look("alert tag: $path", it.key.tag)
            look("toString: $path", it)
            poster.post(it) {}
            executor.runAll()
        }
        problems.forEach { look("alert tag: $path", it.tag) }
        val asked = problems + List(chats.size) { AlertKey.Problem(ProblemKind.UNSENT, it + 1L) }
        asked.forEachIndexed { index, key ->
            poster.problem(key, chats.getOrNull(index - problems.size))
            executor.runAll()
        }
        poster.count(alerts.map { it.key to it.listDateMs }) {}
        executor.runAll()
        posted.forEach { posting(path, it) }
        android.list().forEach {
            look("alert tag: $path", it.tag)
            look("group: $path", it.group)
        }
        files("alerts: $path", folder) { emptySet() }
        folder.deleteRecursively()
    }

    private fun posting(
        path: String,
        posting: Posting,
    ) {
        look("alert tag: $path", posting.tag)
        look("group: $path", posting.group)
        look("toString: $path", posting)
        val shown = AlertTexts(FakeAlertWords()).describe(posting, AlertFacts(AlertPrivacy(), name = MARK_NAME))
        look("group: $path", shown.group)
        look("toString: $path", shown)
        // The address of a button's PendingIntent is made of these and of the tag.
        (shown.buttons.map { it.tap } + shown.content + listOfNotNull(shown.swiped)).forEach {
            look("tap tag: $path", it.tag)
            look("toString: $path", it)
        }
        shown.buttons.forEach { look("toString: $path", it) }
    }
}
