package com.itoolverse.sabsorted

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * PERF-10: no permanent service, and no periodic job but the weekly backup and its overdue check. Neither is built
 * yet; whoever builds them names their file here.
 */
class BackgroundWorkTest {
    private val allowed = emptySet<String>()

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
    fun noManifestAsksToStayInTheForeground() {
        val asking =
            shipped()
                .filter { it.name == "AndroidManifest.xml" }
                .filter { Regex("foregroundService|FOREGROUND_SERVICE").containsMatchIn(it.readText()) }

        assertEquals(emptyList<File>(), asking)
    }
}
