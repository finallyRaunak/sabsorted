package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val MB = 1024 * 1024L

class StorageWatchTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val alerts = FakeMessageAlerts()
    private var free = 500 * MB
    private var ready = true
    private val warning = AlertKey.Problem(ProblemKind.STORAGE_LOW)

    private fun check(at: Long = free) {
        free = at
        val access =
            object : SmsAccess {
                override fun isReady() = ready
            }
        StorageWatch({ free }, File(folder.root, "low"), { alerts }, access).check()
    }

    @Test
    fun itWarnsOnceBelowAHundredAndAgainOnlyAfterTwoHundred() {
        check(100 * MB)
        assertEquals(emptyList<AlertKey>(), alerts.problems)

        check(99 * MB)
        check(10 * MB)
        check(200 * MB)
        check(50 * MB)
        assertEquals(listOf(warning), alerts.problems)

        check(201 * MB)
        assertEquals(listOf<AlertKey>(warning), alerts.removed)
        check(99 * MB)
        assertEquals(listOf(warning, warning), alerts.problems)
    }

    @Test
    fun withoutTheRoleItSaysNothing() {
        ready = false

        check(MB)

        assertEquals(emptyList<AlertKey>(), alerts.problems)
    }
}
