// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

import com.itoolverse.sabsorted.lab.KillKind
import com.itoolverse.sabsorted.lab.KillPoint
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabCrash
import com.itoolverse.sabsorted.lab.LabFlags
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val NOW = 1_800_000_000L
private const val SIM = 1
private const val OK = -1

/** The order of the steps, with the process dying at each of them. */
class PictureMessagesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val store = FakeMmsStore()
    private val alerts = mutableListOf<String>()
    private val asked = mutableListOf<File>()
    private val released = mutableListOf<File>()
    private val acknowledged = mutableListOf<Pair<String, ByteArray>>()
    private var downloadThrows = false
    private var alertDies = false
    private var acknowledgeDies = false
    private lateinit var directory: File
    private lateinit var flags: LabFlags
    private lateinit var log: LabLog
    private var now = NOW

    @Before
    fun setUp() {
        directory = folder.newFolder("pictures")
        log = LabLog(File(folder.root, "events.csv"), elapsedNanos = { 0 }, pid = { 1 })
        flags = LabFlags(folder.newFolder("flags"), log) { throw LabCrash() }
    }

    /** A new one stands for a new process: it has nothing but the store and the files. */
    private fun app() =
        PictureMessages(
            store = store,
            directory = directory,
            alerts =
                object : PictureAlerts {
                    override fun waiting(
                        noticeId: Long,
                        dateSeconds: Long,
                    ) {
                        alerts += "waiting $noticeId"
                    }

                    override fun received(
                        messageId: Long,
                        dateSeconds: Long,
                    ) {
                        if (alertDies) throw LabCrash()
                        alerts += "received $messageId"
                    }

                    override fun unreadable() {
                        alerts += "unreadable"
                    }

                    override fun remove(
                        noticeId: Long,
                        dateSeconds: Long,
                    ) {
                        alerts += "remove $noticeId"
                    }
                },
            transport =
                object : PictureTransport {
                    override fun download(
                        noticeId: Long,
                        attempt: Int,
                        url: String,
                        file: File,
                        subId: Int,
                    ) {
                        check(!downloadThrows)
                        asked += file
                    }

                    override fun acknowledge(
                        noticeId: Long,
                        url: String,
                        message: ByteArray,
                        subId: Int,
                    ) {
                        if (acknowledgeDies) throw LabCrash()
                        acknowledged += url to message
                    }

                    override fun release(file: File) {
                        released += file
                    }
                },
            flags = flags,
            log = log,
            now = { now },
        )

    private fun arm(point: KillPoint) = flags.arm(point, KillKind.PROCESS)

    private fun arrive(bytes: ByteArray = RETRIEVED) = asked.last().writeBytes(bytes)

    private fun notice() = store.notices.single()

    private fun steps(step: LabStep) = log.read().filter { it.step == step }

    private fun assertWhole() {
        val message = store.messages.single()
        assertEquals(BOX_INBOX, message.box)
        assertEquals(2, message.parts.size)
        assertArrayEquals(byteArrayOf(1, 2, 3), message.parts[1].stored())
    }

    private fun assertNothingHalfShown() {
        store.messages.filter { it.box == BOX_INBOX }.forEach { assertEquals(2, it.parts.size) }
        assertTrue(
            "a notice or a whole message",
            store.notices.isNotEmpty() || store.messages.any { it.box == BOX_INBOX },
        )
    }

    @Test
    fun `the notice is saved, then alerted, then fetched`() {
        app().onNotice(NOTICE, SIM)

        assertEquals(listOf("insert notice", "seen"), store.writes)
        assertEquals(listOf("waiting ${notice().id}"), alerts)
        assertEquals(1, asked.size)
        assertEquals("http://10.0.2.2:8000/get/a", notice().contentLocation)
        assertEquals(SIM, notice().subId)
        assertEquals(NOW + 259_200, notice().expiresAt)
        assertEquals(31L, steps(LabStep.VERIFIED).single().value)
    }

    @Test
    fun `the whole file becomes one message and the notice goes`() {
        app().onNotice(NOTICE, SIM)
        arrive()

        app().onFetched(notice().id, OK, 200)

        assertWhole()
        assertEquals(emptyList<StoredNotice>(), store.notices)
        assertEquals(emptyList<String>(), directory.list()!!.toList())
        assertTrue(store.writes.indexOf("commit") < store.writes.indexOf("delete notice"))
    }

    @Test
    fun `a file cut anywhere leaves the notice and no message`() {
        app().onNotice(NOTICE, SIM)
        for (length in listOf(0, 1, RETRIEVED.size / 2, RETRIEVED.size - 1)) {
            arrive(RETRIEVED.copyOf(length))
            assertEquals(PictureState.WAITING, app().finish(notice().id))
        }
        assertEquals(1, store.notices.size)
        assertEquals(0, store.messages.size)
    }

    @Test
    fun `a failed fetch waits, and a retry asks again into another file`() {
        app().onNotice(NOTICE, SIM)
        app().onFetched(notice().id, 4, 500)

        app().recover(fetch = false)
        assertEquals(1, asked.size)
        app().recover(fetch = true)

        assertEquals(2, asked.size)
        assertTrue(asked[0] != asked[1])
    }

    @Test
    fun `an expired notice is not fetched and stays`() {
        app().onNotice(NOTICE, SIM)
        now = NOW + 259_201

        app().recover(fetch = true)

        assertEquals(1, asked.size)
        assertEquals(1, store.notices.size)
    }

    @Test
    fun `a repeat makes one row and no second alert or fetch`() {
        app().onNotice(NOTICE, SIM)

        app().onNotice(NOTICE, SIM)

        assertEquals(1, store.notices.size)
        assertEquals(1, alerts.size)
        assertEquals(1, asked.size)
        assertEquals(listOf(NOTICE_SAVED, NOTICE_REPEAT), steps(LabStep.NOTICE).map { it.value })
    }

    @Test
    fun `a notice that cannot be looked up is saved`() {
        app().onNotice(NOTICE, SIM)
        store.lookupFails = true

        app().onNotice(NOTICE, SIM)

        assertEquals(2, store.rows)
    }

    @Test
    fun `a killed address row does not make a second notice`() {
        store.dropSender = true
        app().onNotice(NOTICE, SIM)
        store.dropSender = false

        app().onNotice(NOTICE, SIM)

        assertEquals("+915550000002", notice().sender)
    }

    @Test
    fun `an unreadable notice and a refused one are kept as they arrived`() {
        app().onNotice(NOTICE.copyOf(9), SIM)
        store.refuse = true
        app().onNotice(NOTICE, SIM)

        val held = directory.listFiles()!!.filter { it.name.startsWith("held-") }
        assertEquals(listOf(9, NOTICE.size), held.map { it.length().toInt() }.sorted())
        assertEquals(listOf("unreadable", "unreadable"), alerts)
        assertEquals(0, asked.size)
    }

    @Test
    fun `a push that is no notice, such as a delivery report, is not shown as a message`() {
        app().onNotice(bytes("8c868d9298543100"), SIM)

        assertEquals(emptyList<String>(), alerts)
        assertEquals(emptyList<String>(), directory.list()!!.toList())
        assertEquals(listOf(NOTICE_OTHER), steps(LabStep.NOTICE).map { it.value })
    }

    @Test
    fun `killed after asking, the answer is used by a new process`() {
        arm(KillPoint.AFTER_FETCH_ASKED)
        assertThrows(LabCrash::class.java) { app().onNotice(NOTICE, SIM) }
        arrive()

        app().onFetched(notice().id, OK, 200)

        assertWhole()
    }

    @Test
    fun `killed at any step of writing, recovery ends with one whole message`() {
        val points = listOf(KillPoint.AFTER_FETCH, KillPoint.BETWEEN_PARTS, KillPoint.BEFORE_NOTICE_REMOVED)
        for (point in points) {
            store.clear()
            app().onNotice(NOTICE, SIM)
            arrive()
            arm(point)
            assertThrows(LabCrash::class.java) { app().onFetched(notice().id, OK, 200) }
            assertNothingHalfShown()

            app().recover(fetch = false)

            assertWhole()
            assertEquals(point.name, 0, store.notices.size)
        }
    }

    @Test
    fun `killed after the notice went, the files are cleared later`() {
        app().onNotice(NOTICE, SIM)
        arrive()
        store.dieAfterNoticeDelete = true
        assertThrows(LabCrash::class.java) { app().onFetched(notice().id, OK, 200) }

        app().recover(fetch = false)

        assertWhole()
        assertEquals(emptyList<String>(), directory.list()!!.toList())
    }

    @Test
    fun `a write the store refuses anywhere leaves only the notice`() {
        for (refused in listOf("insert message", "add address", "add part", "commit")) {
            store.clear()
            app().onNotice(NOTICE, SIM)
            arrive()
            store.refused = refused

            app().onFetched(notice().id, OK, 200)

            assertEquals(refused, 1, store.notices.size)
            assertEquals(refused, 0, store.messages.count { it.box == BOX_INBOX })
            store.refused = ""
        }
    }

    @Test
    fun `a message with fewer addresses than fetched is not committed`() {
        app().onNotice(NOTICE, SIM)
        arrive()
        store.dropAddresses = true

        app().onFetched(notice().id, OK, 200)

        assertEquals(1, store.notices.size)
        assertEquals(0, store.messages.size)
    }

    @Test
    fun `the subject and every address are stored`() {
        app().onNotice(NOTICE, SIM)
        arrive()

        app().onFetched(notice().id, OK, 200)

        assertEquals("Caf\u00e9", store.messages.single().subject)
        assertEquals(
            listOf("+915550000002", "+915550000003", "+915550000004"),
            store.messages
                .single()
                .addresses
                .map { it.first },
        )
    }

    /** Ends the process between two parts, then takes the notice away. */
    private fun killedBetweenPartsAndNoticeGone() {
        app().onNotice(NOTICE, SIM)
        arrive()
        arm(KillPoint.BETWEEN_PARTS)
        assertThrows(LabCrash::class.java) { app().onFetched(notice().id, OK, 200) }
        store.notices.clear()
    }

    @Test
    fun `a half written row is removed and the whole file used though the notice is gone`() {
        killedBetweenPartsAndNoticeGone()

        app().recover(fetch = false)

        assertWhole()
        assertEquals(emptyList<String>(), directory.list()!!.toList())
    }

    @Test
    fun `with the notice gone and no whole file the half row still goes and the file stays`() {
        killedBetweenPartsAndNoticeGone()
        asked.last().writeBytes(RETRIEVED.copyOf(20))

        app().recover(fetch = false)

        assertEquals(0, store.messages.size)
        assertTrue(asked.last().exists())
    }

    @Test
    fun `an answer for a notice that is gone still becomes a message`() {
        app().onNotice(NOTICE, SIM)
        val id = notice().id
        store.notices.clear()
        arrive()

        app().onFetched(id, OK, 200)

        assertWhole()
    }

    @Test
    fun `a message deleted after its notice went is not brought back`() {
        app().onNotice(NOTICE, SIM)
        arrive()
        store.dieAfterNoticeDelete = true
        assertThrows(LabCrash::class.java) { app().onFetched(notice().id, OK, 200) }
        store.messages.clear()

        app().recover(fetch = false)

        assertEquals(0, store.messages.size)
        assertEquals(emptyList<String>(), directory.list()!!.toList())
    }

    @Test
    fun `files of another transaction are not used for a notice with the same id`() {
        app().onNotice(NOTICE, SIM)
        arrive()
        val other = notice().copy(transactionId = "T2")
        store.notices.clear()
        store.notices += other

        assertEquals(PictureState.WAITING, app().finish(other.id))

        assertEquals(listOf(other), store.notices)
        assertEquals(0, store.messages.size)
    }

    @Test
    fun `a fetch Android did not take is an error, and the kill after asking is not reached`() {
        downloadThrows = true
        arm(KillPoint.AFTER_FETCH_ASKED)

        app().onNotice(NOTICE, SIM)

        assertEquals(1, steps(LabStep.ERROR).size)
        assertEquals(0, steps(LabStep.KILLED).size)
    }

    @Test
    fun `a message fetched at once is acknowledged once, to where it was fetched from`() {
        app().onNotice(NOTICE, SIM)
        arrive()
        app().onFetched(notice().id, OK, 200)
        app().recover(fetch = false)

        val (url, message) = acknowledged.single()
        assertEquals("http://10.0.2.2:8000/get/a", url)
        assertArrayEquals(writeAcknowledgement("T1", deferred = false), message)
    }

    @Test
    fun `a message fetched on a retry is acknowledged as fetched later`() {
        app().onNotice(NOTICE, SIM)
        app().onFetched(notice().id, 4, 500)
        app().recover(fetch = true)
        arrive()

        app().onFetched(notice().id, OK, 200, attempt = 2)

        assertArrayEquals(writeAcknowledgement("R1", deferred = true), acknowledged.single().second)
    }

    @Test
    fun `the grant on a file ends with its fetch, and on every file with the operation`() {
        app().onNotice(NOTICE, SIM)
        app().onFetched(notice().id, 4, 500)
        assertEquals(listOf(asked[0]), released)
        app().recover(fetch = true)
        released.clear()
        arrive()

        app().finish(notice().id)

        assertEquals(listOf(asked[1]), released.distinct())
    }

    @Test
    fun `the kill points of picture messages are logged as theirs`() {
        val mine =
            listOf(KillPoint.AFTER_FETCH, KillPoint.AFTER_FETCH_ASKED) +
                listOf(KillPoint.BETWEEN_PARTS, KillPoint.BEFORE_NOTICE_REMOVED)
        KillPoint.entries.drop(1).forEach {
            log.clear()
            arm(it)
            assertThrows(LabCrash::class.java) { flags.reached(it) }
            val area = if (it in mine) LabArea.MMS else LabArea.RECEIVE
            assertEquals(it.name, area, steps(LabStep.KILLED).single().area)
        }
    }

    /** A message committed and never told of, its notice then taken away. */
    private fun committedButNotToldAndNoticeGone(): Long {
        app().onNotice(NOTICE, SIM)
        val id = notice().id
        arrive()
        alertDies = true
        assertThrows(LabCrash::class.java) { app().onFetched(id, OK, 200) }
        alertDies = false
        store.notices.clear()
        alerts.clear()
        return id
    }

    @Test
    fun `a committed message whose notice went is told of once, acknowledged once, and the waiting alert goes`() {
        val id = committedButNotToldAndNoticeGone()

        app().recover(fetch = false)
        app().recover(fetch = false)

        assertEquals(listOf("received ${store.messages.single().id}", "remove $id"), alerts)
        assertEquals(1, acknowledged.size)
        assertEquals(emptyList<String>(), directory.list()!!.toList())
    }

    @Test
    fun `a message told of before the kill is not told of again, and is still acknowledged`() {
        app().onNotice(NOTICE, SIM)
        arrive()
        arm(KillPoint.BEFORE_NOTICE_REMOVED)
        assertThrows(LabCrash::class.java) { app().onFetched(notice().id, OK, 200) }
        store.notices.clear()

        app().recover(fetch = false)

        assertEquals(1, alerts.count { it.startsWith("received") })
        assertEquals(1, alerts.count { it.startsWith("remove") })
        assertEquals(1, acknowledged.size)
    }

    @Test
    fun `an acknowledgement that may have gone is not sent again`() {
        app().onNotice(NOTICE, SIM)
        arrive()
        acknowledgeDies = true
        assertThrows(LabCrash::class.java) { app().onFetched(notice().id, OK, 200) }
        acknowledgeDies = false

        app().recover(fetch = false)

        assertEquals(0, acknowledged.size)
        assertEquals(emptyList<String>(), directory.list()!!.toList())
    }

    @Test
    fun `a committed message deleted before its alert is neither told of nor brought back`() {
        val id = committedButNotToldAndNoticeGone()
        store.messages.clear()

        app().recover(fetch = false)

        assertEquals(listOf("remove $id"), alerts)
        assertEquals(0, store.messages.size)
    }

    @Test
    fun `a notice given its sender after the fetch was asked gives it to the message`() {
        store.dropSender = true
        app().onNotice(NOTICE, SIM)
        store.dropSender = false
        app().onNotice(NOTICE, SIM)
        val hex = RETRIEVED.joinToString("") { "%02x".format(it) }
        arrive(bytes(hex.replaceFirst("8919802b3931353535303030303030322f545950453d504c4d4e00", "")))

        app().onFetched(notice().id, OK, 200)

        assertTrue(
            store.messages
                .single()
                .addresses
                .any { it.first == "+915550000002" },
        )
    }

    /** Told of, then deleted while its notice survived a kill. */
    private fun toldThenDeletedWithTheNoticeLeft() {
        app().onNotice(NOTICE, SIM)
        arrive()
        arm(KillPoint.BEFORE_NOTICE_REMOVED)
        assertThrows(LabCrash::class.java) { app().onFetched(notice().id, OK, 200) }
        store.messages.clear()
        alerts.clear()
    }

    @Test
    fun `a message written again gets its alert again`() {
        toldThenDeletedWithTheNoticeLeft()

        app().recover(fetch = false)

        assertWhole()
        assertEquals(1, alerts.count { it == "received ${store.messages.single().id}" })
    }

    @Test
    fun `a message half written again is still written whole though its notice goes`() {
        toldThenDeletedWithTheNoticeLeft()
        arm(KillPoint.BETWEEN_PARTS)
        assertThrows(LabCrash::class.java) { app().recover(fetch = false) }
        store.notices.clear()

        app().recover(fetch = false)

        assertWhole()
        assertEquals(1, alerts.count { it.startsWith("received") })
    }

    @Test
    fun `a part that reads back differently is not committed`() {
        app().onNotice(NOTICE, SIM)
        arrive()
        store.damageParts = true

        app().onFetched(notice().id, OK, 200)

        assertEquals(1, store.notices.size)
        assertEquals(0, store.messages.size)
    }
}
