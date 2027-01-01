package com.itoolverse.sabsorted.lab.backupflow

import com.itoolverse.sabsorted.backup.run.BackupProblem
import com.itoolverse.sabsorted.backup.run.RunEnd
import com.itoolverse.sabsorted.data.user.BackupFileRow
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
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
        assertEquals(mapOf("backup" to 1, "restore" to 0, "removal" to 0, "xml" to 1), aboutAnswer())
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
}
