// The working files: two previews at once, and the cleaning at a start beside work that is going on.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.RecordSource
import com.itoolverse.sabsorted.data.user.RestoreSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class RestoreScratchTest {
    @get:Rule
    internal val world = RestoreWorld()

    /** The file's reading waits for [gate] after its records, the first time only. */
    private fun RestoreWorld.held(gate: CompletableDeferred<Unit>) {
        var isHeld = false
        val records = listOf(manifest(), sms(1), sms(2))
        files.real = {
            object : RecordSource {
                override val id = byteArrayOf(1, 2, 3)

                override suspend fun each(take: suspend (BackupRecord) -> Unit): ReadEnd {
                    records.forEach { take(it) }
                    if (!isHeld) {
                        isHeld = true
                        gate.await()
                    }
                    return ReadEnd.Complete(2, emptyMap())
                }
            }
        }
    }

    private fun Looked.counted() = (this as? Looked.Ready)?.counts?.let { it.inFile to it.toAdd }

    @Test
    fun twoPreviewsAtOnceDoNotShareAWorkingFile() =
        world.run {
            val gate = CompletableDeferred<Unit>()
            held(gate)

            coroutineScope {
                val first = async(start = CoroutineStart.UNDISPATCHED) { look() }
                val second = async(start = CoroutineStart.UNDISPATCHED) { look() }
                assertTrue("the first still has its file", File(scratchFolder, "look.db").exists())
                gate.complete(Unit)

                assertEquals(listOf(2 to 2, 2 to 2), listOf(first.await().counted(), second.await().counted()))
            }
        }

    @Test
    fun theCleaningAtAStartLeavesARunningPreviewItsFile() =
        world.run {
            val gate = CompletableDeferred<Unit>()
            held(gate)

            coroutineScope {
                val looking = async(start = CoroutineStart.UNDISPATCHED) { look() }
                engine.clearLeftovers()
                val isThere = File(scratchFolder, "look.db").exists()
                gate.complete(Unit)

                assertTrue(isThere)
                assertEquals(2 to 2, looking.await().counted())
            }
        }

    @Test
    fun theCleaningAtAStartLeavesARunningImportItsFiles() =
        world.run {
            val part = File(scratchFolder, "xml-part-made-up.tmp")
            listOf<suspend () -> Unit>(
                {
                    val gate = CompletableDeferred<Unit>()
                    held(gate)
                    coroutineScope {
                        val looking = async(start = CoroutineStart.UNDISPATCHED) { look(RestoreSource.XML) }
                        part.writeText("made up")
                        engine.clearLeftovers()
                        assertTrue("beside a preview", part.exists())
                        gate.complete(Unit)
                        looking.await()
                    }
                },
                {
                    locks.restore.lock()
                    part.writeText("made up")
                    engine.clearLeftovers()
                    assertTrue("beside a run", part.exists())
                    locks.restore.unlock()
                },
            ).forEach { it() }

            engine.clearLeftovers()

            assertFalse("with nothing going on", part.exists())
        }

    @Test
    fun aPreviewCancelledWhileItWaitsStillForgetsThePassphrase() =
        world.run {
            val gate = CompletableDeferred<Unit>()
            held(gate)

            coroutineScope {
                val first = async(start = CoroutineStart.UNDISPATCHED) { look() }
                val second = async(start = CoroutineStart.UNDISPATCHED) { look() }
                second.cancelAndJoin()
                gate.complete(Unit)
                first.await()
            }

            assertEquals(2, files.forgotten)
        }
}
