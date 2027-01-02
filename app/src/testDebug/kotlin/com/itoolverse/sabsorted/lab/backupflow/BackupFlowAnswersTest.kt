package com.itoolverse.sabsorted.lab.backupflow

import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.restore.FileToRestore
import com.itoolverse.sabsorted.backup.restore.Looked
import com.itoolverse.sabsorted.backup.restore.RestoreCounts
import com.itoolverse.sabsorted.backup.restore.RestoreProblem
import com.itoolverse.sabsorted.backup.restore.RestoreProgress
import com.itoolverse.sabsorted.backup.run.BackupProblem
import com.itoolverse.sabsorted.backup.run.RunEnd
import com.itoolverse.sabsorted.data.user.BackupFileRow
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.removal.RemovalWait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val NOW = 1_800_000_000_000L

private fun record(
    seq: Long,
    isVerified: Boolean,
    messages: Int = 7,
) = BackupFileRow(
    seq = seq,
    name = "secret-name-$seq",
    uri = "content://made-up/$seq",
    createdAt = NOW,
    messageCount = messages,
    verifiedAt = NOW.takeIf { isVerified },
    isProtected = true,
)

private fun operation(state: OperationState) = OperationRow(1, OperationType.BACKUP, state, null, NOW, NOW)

class BackupFlowAnswersTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `about says which lanes are joined`() {
        assertEquals(mapOf("backup" to 1, "restore" to 1, "removal" to 1, "xml" to 1), aboutAnswer())
    }

    @Test
    fun `a run that ended well tells of the last checked file`() {
        val answer = backupAnswer(RunEnd.Done, listOf(record(1, true, 5), record(2, true, 9), record(3, false, 99)))

        assertEquals("DONE", answer["end"])
        assertEquals("NONE", answer["problem"])
        assertEquals(9, answer["messages"])
        assertEquals(true, answer["protected"])
    }

    @Test
    fun `a run that did not end well is never called done`() {
        val paused = backupAnswer(RunEnd.Failed(BackupProblem.NO_FOLDER), emptyList())
        val failed = backupAnswer(RunEnd.Failed(BackupProblem.WRITE_FAILED), emptyList())

        assertEquals("PAUSED" to "NO_FOLDER", paused["end"] to paused["problem"])
        assertEquals("FAILED" to "WRITE_FAILED", failed["end"] to failed["problem"])
        val full = backupAnswer(RunEnd.Failed(BackupProblem.LOW_WORKING_STORAGE), emptyList())
        assertEquals("PAUSED", full["end"])
        assertEquals("FAILED", backupAnswer(RunEnd.Busy, emptyList())["end"])
        assertEquals("FAILED", backupAnswer(RunEnd.NotWanted, emptyList())["end"])
        assertEquals("FAILED", backupAnswer(null, emptyList())["end"])
    }

    @Test
    fun `the state counts what is unverified and names no file`() {
        val files = listOf("content://made-up/2" to 120L, "content://made-up/other" to 0L)

        val answer =
            stateAnswer(listOf(record(1, false), record(2, true)), operation(OperationState.WAITING), false, files)

        assertEquals("WAITING", answer["backup"])
        assertEquals("NONE", answer["restore"])
        assertEquals(1, answer["unverified"])
        assertEquals(
            listOf(mapOf("bytes" to 120L, "record" to 2L), mapOf("bytes" to 0L, "record" to null)),
            answer["files"],
        )
        assertFalse(answer.toString().contains("secret-name"))
        assertFalse(answer.toString().contains("made-up"))
    }

    @Test
    fun `a backup that is over is none, and a restore that runs is told`() {
        val answer = stateAnswer(emptyList(), operation(OperationState.DONE), true, emptyList())

        assertEquals("NONE", answer["backup"])
        assertEquals("RUNNING", answer["restore"])
    }

    @Test
    fun `a database that cannot be read gives no count of the unverified`() {
        assertFalse("unverified" in stateAnswer(null, null, false, emptyList()))
    }

    @Test
    fun `the calls are the lines of the record`() {
        val file = File(folder.root, "calls")

        assertEquals(0, callsIn(file))
        file.writeText("A.a\nB.b\n")
        assertEquals(2, callsIn(file))
    }

    @Test
    fun `the seeded messages are numbered and marked, and each is its own`() {
        val plan = seedPlan(sms = 6, mms = 2, start = 100, nowMs = NOW)

        assertEquals(6, plan.count { !it.isPicture })
        assertEquals(2, plan.count { it.isPicture })
        assertEquals((100..107).map { "msg %06d made up zq7marker".format(it) }, plan.map { it.body })
        assertEquals(8, plan.map { it.dateMs }.toSet().size)
        assertTrue(plan.all { it.dateMs < NOW })
        // The store shows another app only the inbox and what was sent, and that is all that is written.
        assertTrue(plan.any { it.incoming } && plan.any { !it.incoming })
        assertTrue(plan.filter { !it.incoming }.all { it.address.startsWith("+") })
    }

    private val counts = RestoreCounts(9, 3, 6, emptyMap(), 0)

    private fun ready() =
        Looked.Ready(FileToRestore(RestoreSource.XML, "file:///made-up"), counts, false, ByteArray(0), null)

    @Test
    fun `a restore says how it ended and how much it added`() {
        val progress =
            RestoreProgress(OperationState.DONE, added = 6, skipped = 1, toAdd = 6, alreadyHere = 2, refused = 3)

        val answer = restoreAnswer(ready(), progress)

        assertEquals("DONE", answer["end"])
        assertEquals("DONE", answer["state"])
        assertEquals("NONE", answer["problem"])
        assertEquals(6, answer["added"])
        assertEquals(1, answer["skipped"])
        assertEquals(2, answer["alreadyHere"])
        assertEquals(3, answer["refused"])
        assertEquals(3, answer["onPhone"])
        assertFalse("made-up" in answer.toString())
    }

    @Test
    fun `a restore that never began or did not end is never done`() {
        assertEquals("REFUSED", restoreAnswer(Looked.Refused(FileProblem.DAMAGED), null)["end"])
        assertEquals("DAMAGED", restoreAnswer(Looked.Refused(FileProblem.DAMAGED), null)["problem"])
        assertEquals("UNABLE", restoreAnswer(Looked.Unable(RestoreProblem.NO_ROLE), null)["end"])
        assertEquals("NOT_BEGUN", restoreAnswer(ready(), null)["end"])
        assertEquals("NO_FILE", restoreAnswer(null, null)["end"])
        val paused = RestoreProgress(OperationState.PAUSED, RestoreProblem.STORAGE_FULL)
        assertEquals("PAUSED", restoreAnswer(ready(), paused)["end"])
        assertEquals("STORAGE_FULL", restoreAnswer(ready(), paused)["problem"])
    }

    @Test
    fun `a removal is done only when none of the messages is left`() {
        assertEquals("DONE", removeAnswer(left = 0, removed = 3, stopped = null)["end"])
        val kept = removeAnswer(left = 1, removed = 2, stopped = RemovalWait.CLOCK)
        assertEquals("FAILED", kept["end"])
        assertEquals("CLOCK", kept["stopped"])
        assertEquals(1, kept["left"])
    }

    @Test
    fun `a restore tells the counts of what was added, there, refused and passed over`() {
        val progress =
            RestoreProgress(
                state = OperationState.DONE,
                added = 5,
                alreadyHere = 4,
                refused = 3,
                skipped = 2,
                choicesSkipped = 1,
                blockedSenders = 6,
            )

        val answer = restoreAnswer(ready(), progress)

        assertEquals(
            listOf<Any?>(5, 4, 3, 2, 1, 6),
            listOf("added", "alreadyHere", "refused", "skipped", "choicesSkipped", "blockedSenders").map(answer::get),
        )
    }

    @Test
    fun `a sender on a list is told by a digest and never by its key`() {
        val told = listedAnswer("BLOCKED", listOf("+15550000001", "+447700900123"))

        assertEquals(2, told.size)
        assertTrue(told.all { it.startsWith("BLOCKED:") && "555" !in it.removePrefix("BLOCKED:").take(3) })
        assertFalse(told.any { "+1555" in it || "+44" in it })
        assertEquals(told, listedAnswer("BLOCKED", listOf("+447700900123", "+15550000001")))
    }
}
