package com.itoolverse.sabsorted.messaging.alert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StoredSummaryFileTest {
    @get:Rule val folder = TemporaryFolder()

    private val path get() = folder.root.resolve("alert_summary")

    @Test
    fun whatIsWrittenIsReadBack() {
        val state = SummaryState(listOf(Counted("SMS:1:2", 2, true, toldAs = 7), Counted("HELD:made-up", 3, false)))

        assertTrue(StoredSummaryFile(path).write(state))
        assertEquals(state, StoredSummaryFile(path).read())

        assertTrue(StoredSummaryFile(path).write(SummaryState()))
        assertEquals(SummaryState(), StoredSummaryFile(path).read())
    }

    @Test
    fun aMissingOrDamagedFileCountsNothing() {
        assertEquals(SummaryState(), StoredSummaryFile(path).read())
        path.writeText("1\ntrue\nSMS:1")
        assertEquals(SummaryState(), StoredSummaryFile(path).read())
    }

    @Test
    fun aChatGroupIsTheSameAfterARestartAndDiffersByInstall() {
        val key = folder.root.resolve("chat_key")
        val name = KeyedChatGroups(key, later = { it.run() }).of("+910000000001")

        assertEquals(name, KeyedChatGroups(key, later = { it.run() }).of("+910000000001"))
        assertNotEquals(name, KeyedChatGroups(key, later = { it.run() }).of("+910000000002"))
        assertNotEquals(name, KeyedChatGroups(folder.root.resolve("other"), later = { it.run() }).of("+910000000001"))
        assertTrue("0000000001" !in name)
    }
}
