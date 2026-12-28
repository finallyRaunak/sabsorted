// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import com.itoolverse.sabsorted.lab.KillKind
import com.itoolverse.sabsorted.lab.KillPoint
import com.itoolverse.sabsorted.lab.LabCrash
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.insertRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IncomingHandlerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var phone: Phone

    @Before
    fun setUp() {
        phone = Phone(folder.root)
        phone.reserve.prepare()
    }

    private fun kill(
        point: KillPoint,
        message: IncomingSms = sms(),
    ) {
        phone.flags.arm(point, KillKind.CRASH)
        assertThrows(LabCrash::class.java) { phone.handler().handle(message) }
        phone.restart()
    }

    private fun held() = phone.held.complete() + phone.reserve.complete()

    @Test
    fun `saves, then alerts, then marks seen`() {
        phone.handler().handle(sms())

        assertEquals(
            listOf(LabStep.RECEIVED, LabStep.SAVED, LabStep.ALERTED, LabStep.SEEN_SET),
            phone.steps(),
        )
        assertTrue(
            phone.store.rows
                .single()
                .seen,
        )
        assertEquals(1, phone.alerts.posts.size)
        assertEquals(
            "SMS:1:$NOW",
            phone.alerts.posts
                .single()
                .tag,
        )
    }

    @Test
    fun `an alert that is not allowed leaves the row unseen`() {
        phone.alerts.allowed = false

        phone.handler().handle(sms())

        assertEquals(
            false,
            phone.store.rows
                .single()
                .seen,
        )
    }

    @Test
    fun `a code goes to the codes channel`() {
        phone.handler().handle(sms("Your OTP is 123456. Made up."))
        phone.handler().handle(sms("Order 123456 is on the way", sentAt = 0))
        phone.handler().handle(sms("123 is your OTP", sentAt = 0))

        assertEquals(
            listOf(LabChannel.CODES, LabChannel.OTHER, LabChannel.OTHER),
            phone.alerts.posts.map { it.channel },
        )
    }

    @Test
    fun `before the save nothing is kept, the known gap`() {
        kill(KillPoint.BEFORE_SAVE)
        phone.recovery().run()

        assertTrue(phone.store.rows.isEmpty() && held().isEmpty() && phone.alerts.posts.isEmpty())
    }

    @Test
    fun `during a refusal nothing is kept yet`() {
        phone.flags.refuseStore = true
        kill(KillPoint.DURING_REFUSAL)

        assertTrue(phone.store.rows.isEmpty() && held().isEmpty() && phone.alerts.posts.isEmpty())
    }

    @Test
    fun `after the save and before the alert, recovery alerts once`() {
        listOf(KillPoint.AFTER_SAVE, KillPoint.BEFORE_ALERT).forEach { point ->
            val case = Phone(folder.newFolder())
            case.flags.arm(point, KillKind.CRASH)
            assertThrows(LabCrash::class.java) { case.handler().handle(sms()) }
            case.restart()
            assertEquals(
                false,
                case.store.rows
                    .single()
                    .seen,
            )
            assertTrue(case.alerts.posts.isEmpty())

            case.now += 20_000
            case.recovery().run()

            assertEquals(1, case.alerts.posts.size)
            assertEquals(1, case.store.rows.size)
            assertTrue(
                case.store.rows
                    .single()
                    .seen,
            )
        }
    }

    @Test
    fun `after the alert, recovery posts again under the same tag`() {
        kill(KillPoint.AFTER_ALERT)
        assertEquals(
            false,
            phone.store.rows
                .single()
                .seen,
        )
        assertEquals(1, phone.alerts.posts.size)

        phone.recovery().run()

        assertEquals(2, phone.alerts.posts.size)
        assertEquals(1, phone.alerts.shownTags.size)
        assertTrue(
            phone.store.rows
                .single()
                .seen,
        )
    }

    @Test
    fun `a message held and then killed ends as one row with an alert`() {
        listOf(KillPoint.AFTER_SAVE, KillPoint.BEFORE_ALERT, KillPoint.AFTER_ALERT).forEach { point ->
            listOf(false, true).forEach { fileRefused ->
                val case = Phone(folder.newFolder())
                case.reserve.prepare()
                case.flags.refuseStore = true
                case.flags.refuseFile = fileRefused
                case.flags.arm(point, KillKind.CRASH)
                assertThrows(LabCrash::class.java) { case.handler().handle(sms()) }
                case.restart()
                assertEquals(1, case.held.complete().size + case.reserve.complete().size)

                case.flags.refuseStore = false
                case.recovery().run()

                assertEquals(1, case.store.rows.size)
                assertTrue(
                    case.store.rows
                        .single()
                        .seen,
                )
                assertEquals(1, case.alerts.shownTags.size)
                assertEquals(0, case.held.complete().size + case.reserve.complete().size)
            }
        }
    }

    @Test
    fun `a store that refuses by null, 0 or an exception leads to a held file`() {
        val refusals = listOf<() -> Long>({ insertRow { null } }, { 0 }, { error("refused") })

        refusals.forEach { refusal ->
            phone.store.refusal = refusal
            phone.handler().handle(sms())
        }

        assertEquals(3, phone.held.complete().size)
        assertTrue(phone.held.complete().all { it.alerted && !it.tried })
        assertEquals(3, phone.alerts.shownTags.size)
    }

    @Test
    fun `a refused file goes to the reserve, a refused reserve to the last copy`() {
        phone.flags.refuseStore = true
        phone.flags.refuseFile = true
        phone.handler().handle(sms())

        assertEquals(1, phone.reserve.complete().size)
        assertTrue(
            phone.reserve
                .complete()
                .single()
                .alerted,
        )

        phone.flags.refuseReserve = true
        val long = "क्षि😀".repeat(600)
        phone.handler().handle(sms(long))

        assertEquals(1, phone.reserve.complete().size)
        assertEquals(
            long,
            phone.alerts.lastCopies
                .single()
                .joinToString(""),
        )
        assertTrue(LabStep.LAST_COPY in phone.steps())
    }

    @Test
    fun `two identical messages give two rows and one alert`() {
        phone.handler().handle(sms())
        phone.handler().handle(sms())

        assertEquals(2, phone.store.rows.size)
        assertEquals(
            2,
            phone.store.rows
                .map { it.sms.arrivedAt }
                .toSet()
                .size,
        )
        assertTrue(phone.store.rows.all { it.seen })
        assertEquals(1, phone.alerts.posts.size)
    }

    @Test
    fun `without a sent time two identical messages are both alerted`() {
        phone.handler().handle(sms(sentAt = 0))
        phone.handler().handle(sms(sentAt = 0))

        assertEquals(2, phone.alerts.shownTags.size)
    }

    @Test
    fun `two identical messages that were both held give two rows`() {
        phone.flags.refuseStore = true
        phone.handler().handle(sms())
        phone.handler().handle(sms())
        phone.flags.refuseStore = false
        phone.restart()

        phone.recovery().run()

        assertEquals(2, phone.store.rows.size)
    }

    @Test
    fun `a log that cannot be written loses nothing`() {
        // A directory where the log file should be: every write to it fails.
        folder.root.resolve("events.csv").mkdirs()

        phone.handler().handle(sms())

        assertTrue(
            phone.store.rows
                .single()
                .seen,
        )
        assertEquals(1, phone.alerts.posts.size)
    }
}
