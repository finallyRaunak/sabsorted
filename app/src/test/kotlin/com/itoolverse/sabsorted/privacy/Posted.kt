// Alerts as the app's own poster posts them, and an error as the app's own handler takes it.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.messaging.alert.AlertFacts
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertPrivacy
import com.itoolverse.sabsorted.messaging.alert.AlertTexts
import com.itoolverse.sabsorted.messaging.alert.CheckedPoster
import com.itoolverse.sabsorted.messaging.alert.KeyedChatGroups
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.alert.ShownAlerts
import com.itoolverse.sabsorted.messaging.alert.StoredSummaryFile
import com.itoolverse.sabsorted.messaging.fake.FakeAlertClock
import com.itoolverse.sabsorted.messaging.fake.FakeAlertWords
import com.itoolverse.sabsorted.messaging.fake.FakeLife
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeSeenMarks
import com.itoolverse.sabsorted.messaging.fake.FakeShownAlerts
import com.itoolverse.sabsorted.messaging.fake.ManualExecutor
import com.itoolverse.sabsorted.messaging.hand.EndRecordFile
import com.itoolverse.sabsorted.messaging.hand.InHand
import com.itoolverse.sabsorted.messaging.hand.OwnEnd
import java.io.File
import java.nio.file.Files
import java.util.Base64

/**
 * The key of the group names, the same at every run: a random one now and then spells a piece of a mark in a
 * name, and the test would fail by chance.
 */
internal val FIXED_KEY: String = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })

/** Writes without waiting for the disk, which the real one does at every write. */
private val UNWAITED =
    object : SafeFiles() {
        override fun sync(path: File) = Unit
    }

/** An error that reaches the handler for what nothing caught; the watcher reads what that leaves in files. */
internal fun Watch.ownEnd(
    path: String,
    error: Throwable,
) {
    val folder = Files.createTempDirectory("ends").toFile()
    val record = EndRecordFile(folder).also { it.prepare() }
    OwnEnd(InHand(), record, { 1L }, {}, 1, { 1L }, { 1 }, waitMs = 0)
        .uncaughtException(Thread.currentThread(), error)
    disk("end record: $path")
    folder.deleteRecursively()
}

/** The alerts of failed sends, kept to be posted: in every process of one phone. */
internal class NotedProblems : MessageAlerts by FakeMessageAlerts() {
    val keys = mutableListOf<AlertKey.Problem>()
    val chats = mutableListOf<String>()

    override fun problem(
        key: AlertKey.Problem,
        chatKey: String?,
    ) {
        keys += key
        chatKey?.let { chats += it }
    }
}

/**
 * Each of [alerts], and a "not sent" alert for each of [chats], posted by the app's own poster: tags, group
 * names, what a tap says of itself and the files the poster keeps. The notification itself may hold all.
 */
internal fun Watch.alerts(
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
    val key = File(folder, "chat_group_key").apply { writeText(FIXED_KEY) }
    val groups = KeyedChatGroups(key, UNWAITED) { it.run() }
    val summary = StoredSummaryFile(File(folder, "alert_summary"), UNWAITED)
    val poster = CheckedPoster(port, FakeSeenMarks(), summary, groups, clock, executor, 50)
    alerts.forEach {
        look("alert tag: $path", it.key.tag)
        look("toString: $path", it)
        poster.post(it) {}
        executor.runAll()
    }
    problems.forEach { look("alert tag: $path", it.tag) }
    val unsent = List(chats.size) { AlertKey.Problem(ProblemKind.UNSENT, it + 1L) }
    unsent.zip(chats).forEach { (key, chat) ->
        poster.problem(key, chat)
        executor.runAll()
    }
    poster.count(alerts.map { it.key to it.listDateMs }) {}
    executor.runAll()
    posted.forEach { posting(path, it) }
    android.list().forEach {
        look("alert tag: $path", it.tag)
        look("group: $path", it.group)
    }
    disk("alerts: $path")
    folder.deleteRecursively()
}

private fun Watch.posting(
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
