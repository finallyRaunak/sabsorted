package com.itoolverse.sabsorted

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * PERF-10: no permanent service, and no periodic job but the weekly backup and its daily look for a late one.
 */
class BackgroundWorkTest {
    private val allowed = setOf("BackupJobs.kt")

    private val repeatsOrStays =
        Regex("PeriodicWork|AlarmManager|JobScheduler|JobInfo|setForeground|startForeground|ForegroundInfo")

    // What ships: not the debug Lab. Unit tests run with the module directory as the working directory.
    private fun shipped() = listOf("main", "foss", "play").flatMap { File("src", it).walk().filter(File::isFile) }

    @Test
    fun noJobRepeatsAndNoServiceStaysInTheForeground() {
        val found =
            shipped()
                .filter { it.extension == "kt" || it.extension == "java" }
                .filter { repeatsOrStays.containsMatchIn(it.readText()) }
                .map { it.name }

        assertEquals(allowed, found.toSet())
    }

    @Test
    fun theBackupHasTwoRepeatingJobsAndNoOther() {
        val jobs = shipped().single { it.name in allowed }.readText()

        assertEquals(2, Regex("""enqueueUniquePeriodicWork\(""").findAll(jobs).count())
        assertFalse(Regex("AlarmManager|JobScheduler|JobInfo|setForeground|ForegroundInfo").containsMatchIn(jobs))
    }

    @Test
    fun noManifestAsksToStayInTheForeground() {
        val asking =
            shipped()
                .filter { it.name == "AndroidManifest.xml" }
                .filter { Regex("foregroundService|FOREGROUND_SERVICE").containsMatchIn(it.readText()) }

        assertEquals(emptyList<File>(), asking)
    }
}
